package org.realisticworldgen.fabric;

import java.util.Set;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** A personal bench, even when two players share one village workstation. All three
 * stacks belong to the user. Only an explicit, successful chart order pays for an item. */
public final class ProspectorMenu extends AbstractContainerMenu {
    public static final MenuType<ProspectorMenu> TYPE=new MenuType<>(ProspectorMenu::new,FeatureFlags.VANILLA_SET);
    public static final int STUDY=0,ORDER=1;
    private static final int FIND=0,REFERENCE=1,RESULT=2,INVENTORY=3,END=39;
    private static final String KEY="menu.realistic_worldgen.prospector.";
    private final Inventory inventory;
    private final ServerLevel level;
    private final BlockPos table;
    private final ContainerLevelAccess access;
    private boolean closed;
    // Zero is idle. Synchronize the selected mineral separately from transient study reports.
    private final DataSlot ordering=DataSlot.standalone();
    private ProspectorOrders.Pending pending;
    private ProspectorOrders.Resume resume;
    private long lastStudy=Long.MIN_VALUE;
    private Report feedback;
    private Task cached;
    private Set<String> observed=Set.of();
    private final SimpleContainer tray=new SimpleContainer(INVENTORY) {
        @Override public void setChanged() {
            super.setChanged();
            cached=null;
            feedback=null;
        }
    };

    // The client sends a standard menu button, never a world position, price or stack.
    // Only the player who made the request should see its translated report.
    public record Report(int menu, Component line, int button) implements CustomPacketPayload {
        public Report(int menu, Component line) {this(menu,line,STUDY);}
        boolean appliesTo(int selected) {return button==STUDY||button==ORDER+selected;}
        public static final Type<Report> TYPE=new Type<>(Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"table_report"));
        static final StreamCodec<RegistryFriendlyByteBuf,Report> STREAM=StreamCodec.of((b,v)->{
            b.writeVarInt(v.menu);
            b.writeVarInt(v.button);
            ComponentSerialization.STREAM_CODEC.encode(b,v.line);
        },b->{
            int menu=b.readVarInt(),button=b.readVarInt();
            return new Report(menu,ComponentSerialization.STREAM_CODEC.decode(b),button);
        });
        @Override public Type<Report> type(){return TYPE;}
        public void apply(Player player) {
            if(player!=null&&player.containerMenu instanceof ProspectorMenu open&&open.containerId==menu&&!open.closed)
                open.feedback=this;
        }
    }

    static void register() {
        Registry.register(BuiltInRegistries.MENU,ProspectorContent.id("prospecting_table"),TYPE);
        PayloadTypeRegistry.clientboundPlay().register(Report.TYPE,Report.STREAM);
    }

    private static final class Input extends Slot {
        Input(SimpleContainer tray,int index,int x,Section section) {super(tray,index,x,33,section);}
        @Override public int getMaxStackSize() {return 1;}
    }

    public ProspectorMenu(int id,Inventory inventory) {this(id,inventory,null,null);}
    ProspectorMenu(int id,Inventory inventory,ServerLevel level,BlockPos table) {
        super(TYPE,id);
        this.inventory=inventory;
        this.level=level;
        this.table=table;
        this.access=level==null?ContainerLevelAccess.NULL:ContainerLevelAccess.create(level,table);
        addSlot(new Input(tray,FIND,18,Slot.Section.INPUT));
        addSlot(new Input(tray,REFERENCE,59,Slot.Section.SECOND_INPUT));
        addSlot(new Slot(tray,RESULT,226,183,Slot.Section.RESULT) {
            @Override public boolean mayPlace(ItemStack stack){return false;}
        });
        addStandardInventorySlots(inventory,10,130);
        addDataSlot(ordering);
    }

    @Override public boolean stillValid(Player player) {
        return !closed&&inventory.player==player&&player.isAlive()&&!player.isSpectator()
                &&(level==null||level==player.level()&&level.isLoaded(table)
                    &&stillValid(access,player,ProspectorContent.TABLE));
    }

    @Override public void removed(Player player) {
        if(closed||player!=inventory.player)return;
        closed=true;
        resume=null;
        if(pending!=null) {
            pending.cancel();
            pending=null;
            ordering.set(0);
        }
        super.removed(player);
        // Handles disconnect, death and full inventories exactly as a crafting table does.
        if(level!=null)clearContainer(player,tray);
    }

    private static Component text(String key) {return Component.translatable(KEY+key);}
    public int count(){return ProspectorOrders.count();}
    public Component name(int i){return ProspectorOrders.name(i);}
    public ItemStack icon(int i){return ProspectorOrders.icon(i);}
    public int price(int i){return ProspectorOrders.price(i);}
    public boolean afford(int i){return i>=0&&i<count()&&ProspectorOrders.afford(inventory,i);}
    public boolean ordering(){return ordering.get()>0;}
    /** Only the portion of each plain ingredient that would be spent. */
    public record Payment(int emeralds,int price,boolean compass) {
        public boolean ready(){return price>0&&emeralds==price&&compass;}
    }
    // Never present a shortfall while working, moving a stack or collecting a paid chart.
    public Payment quote(int i) {
        if(closed||ordering()||!getCarried().isEmpty()||!tray.getItem(RESULT).isEmpty()||i<0||i>=count())return null;
        return ProspectorOrders.quote(inventory,i);
    }
    public boolean canBuy(int i){
        var offer=quote(i);
        return offer!=null&&offer.ready();
    }

    private enum Task { EMPTY, SECOND, INVALID, QUIET, ASSAY, BIND, RECORD, ROCK, GUIDE, TEST, READ, ANNOTATE, METALS, RIB }
    private static boolean book(ItemStack stack) {
        return stack.is(Items.BOOK)||ProspectorGuide.marked(stack);
    }
    private static boolean lens(ItemStack stack){return stack.getItem() instanceof HandLensItem;}
    private static boolean chart(ItemStack stack){return SurveyTable.lead(stack)!=null;}

    // Compare only the two silver field samples and the three gold finds in the pan
    // tables. A display name, rubbing or host block is not a loose metal sample.
    private static Identifier itemId(ItemStack stack) {
        return stack.isEmpty()?null:BuiltInRegistries.ITEM.getKey(stack.getItem());
    }
    private static boolean silver(Identifier id) {
        return id!=null&&id.getNamespace().equals(RealisticWorldgen.ID)
                &&(id.getPath().equals("silver_nugget")||id.getPath().equals("raw_silver"));
    }
    static boolean metals(Identifier first,Identifier second) {
        var gold=silver(first)?second:silver(second)?first:null;
        if(gold==null)return false;
        return gold.getNamespace().equals("minecraft")
                ?gold.getPath().equals("gold_nugget")||gold.getPath().equals("raw_gold")
                :gold.getNamespace().equals(RealisticWorldgen.ID)&&gold.getPath().equals("gold_flake");
    }
    static Component metalSigns(Identifier first,Identifier second) {
        if(!metals(first,second))return text("hint.invalid");
        var threads=text("metals.silver");
        var flakes=text("metals.gold");
        boolean pale=silver(first);
        return Component.translatable(KEY+"metals.signs",pale?threads:flakes,pale?flakes:threads);
    }

    // Field lessons from two portable rocks. A traded stone is just as useful, and proves no local deposit.
    private static final Identifier JASPILITE=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"jaspilite");
    private static final Identifier SKARN=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"skarn");
    private static final Identifier QUARTZITE=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"quartzite");
    private static final Identifier GREISEN=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"greisen");
    private static final Identifier CALCITE=Identifier.withDefaultNamespace("calcite");

    static String ribNote(Identifier first,Identifier second,Set<String> known) {
        if(second==null) return QUARTZITE.equals(first)||GREISEN.equals(first)||CALCITE.equals(first)
                ?"rib."+first.getPath():null;
        // The iron page compares two different host settings, not a shared vein.
        if((JASPILITE.equals(first)&&SKARN.equals(second))||(SKARN.equals(first)&&JASPILITE.equals(second))) {
            if(known.contains("iron"))return known.contains("copper")?"rib.banded_both":"rib.banded_iron";
            return known.contains("copper")?"rib.banded_copper":"rib.banded_contact";
        }
        var foot=QUARTZITE.equals(first)?second:QUARTZITE.equals(second)?first:null;
        if(GREISEN.equals(foot))return known.contains("tin")?"rib.tin":"rib.greisen_seam";
        if(!CALCITE.equals(foot))return null;
        if(known.contains("gold"))return known.contains("silver")?"rib.both":"rib.gold";
        return known.contains("silver")?"rib.silver":"rib.pale_seam";
    }

    private Task classify(Set<String> known) {
        var first=tray.getItem(FIND);
        var second=tray.getItem(REFERENCE);
        if(first.getCount()>1||second.getCount()>1)return Task.QUIET;
        // Lens observations never identify specimens or add pages to a guide.
        if(lens(first)||lens(second))return Task.QUIET;
        String sample=SampleCatalog.key(first),other=SampleCatalog.key(second);
        if(other!=null&&!known.contains(other))return Task.QUIET;
        if(sample!=null&&!known.contains(sample)) {
            return second.is(Items.FLINT)||book(second)&&ProspectorGuide.read(second)!=null
                    ?Task.ASSAY:Task.QUIET;
        }
        if(first.isEmpty()) {
            if(book(second)&&!known.isEmpty()&&GuideDiscoveries.pending(second,known))return Task.BIND;
            if(second.isEmpty())return Task.EMPTY;
            return book(second)||second.is(Items.FLINT)?Task.SECOND:Task.QUIET;
        }
        if(chart(first)) {
            if(second.isEmpty())return Task.READ;
            return ProspectorGuide.marked(second)&&ProspectorGuide.read(second)!=null?Task.ANNOTATE:Task.QUIET;
        }
        if(sample!=null&&book(second))return ProspectorGuide.read(second)!=null?Task.BIND:Task.QUIET;
        if(!second.isEmpty()&&metals(itemId(first),itemId(second)))return Task.METALS;
        if(sample==null&&other==null&&ribNote(itemId(first),itemId(second),known)!=null)return Task.RIB;
        if(!ProspectorGuide.canStudy(first,second)) {
            if(second.isEmpty()&&ProspectorGuide.fieldRock(ProspectorGuide.rock(first)))return Task.ROCK;
            return sample!=null||other!=null||GossanTrail.stain(first)||GossanTrail.stain(second)
                    ||ProspectorGuide.rock(first)!=null?Task.QUIET:Task.INVALID;
        }
        if(book(second))return Task.RECORD;
        return second.isEmpty()?Task.GUIDE:Task.TEST;
    }
    // Client and server both use the owner's immutable knowledge snapshot. A change can
    // arrive independently of a slot update, e.g. learning with retained flint.
    private Task task(){
        var known=SampleKnowledge.known(inventory.player);
        if(cached==null||!observed.equals(known)) {
            observed=known;
            cached=classify(known);
        }
        return cached;
    }
    public boolean canStudy(){
        if(ordering())return false;
        return !closed&&getCarried().isEmpty()&&switch(task()) {
            case EMPTY,SECOND,INVALID,QUIET -> false;
            default -> true;
        };
    }
    public Component action(){
        return text("act."+switch(task()){
            case ASSAY -> "assay";
            case BIND,RECORD -> "record";
            case TEST,METALS -> "compare";
            case RIB -> tray.getItem(REFERENCE).isEmpty()?"study":"compare";
            case READ -> "check";
            case ANNOTATE -> "write";
            default -> "study";
        });
    }
    public Component hint(){
        if(ordering())return ProspectorOrders.searching(ordering.get()-1);
        // A delayed study response must never narrate a newly inserted lens.
        if(feedback==null)return instructions();
        if(feedback.button==STUDY&&(lens(tray.getItem(FIND))||lens(tray.getItem(REFERENCE))))return Component.empty();
        // A predicted slot move can beat the previous study reply to this same menu.
        // Recheck when displaying it, since the reader's knowledge sync can arrive separately.
        if(feedback.button==STUDY && feedback.line.getContents() instanceof TranslatableContents tip
                && tip.getKey().startsWith(KEY+"rib.")) {
            if(task()!=Task.RIB)return instructions();
            String note=ribNote(itemId(tray.getItem(FIND)),itemId(tray.getItem(REFERENCE)),observed);
            if(!tip.getKey().equals(KEY+note))return instructions();
        }
        return feedback.line;
    }
    // Keep study results while browsing. A late reply for a different mineral must not
    // look like a rejection of the newly selected chart.
    public Component hint(int selected) {
        if(ordering())return hint();
        if(!getCarried().isEmpty())return text("hint.cursor");
        if(feedback!=null&&!feedback.appliesTo(selected)&&tray.getItem(RESULT).isEmpty())return instructions();
        return hint();
    }
    private Component instructions() {
        // Never disclose a specimen, a compatible host or a lens observation on insertion.
        return switch(task()) {
            case EMPTY -> text("hint.empty");
            case SECOND -> text("hint.second");
            case INVALID -> text("hint.invalid");
            case READ -> text("hint.read");
            case ANNOTATE -> text("hint.annotate");
            default -> Component.empty();
        };
    }

    private Component study(ServerPlayer player) {
        var first=tray.getItem(FIND);
        var second=tray.getItem(REFERENCE);
        if(task()==Task.ASSAY) {
            String key=SampleCatalog.key(first);
            if(key==null||!SampleKnowledge.learn(player,key))return text("test_failed");
            if(second.is(Items.FLINT))return text("tested");
            return bind(player,second);
        }
        if(task()==Task.BIND) {
            GuideDiscoveries.refresh(player);
            return bind(player,second);
        }
        if(task()==Task.ROCK)return ProspectorGuide.rockNote(ProspectorGuide.rock(first));
        if(task()==Task.RIB) {
            var note=ribNote(itemId(first),itemId(second),SampleKnowledge.known(player));
            return note==null?Component.empty():text(note);
        }
        if(task()==Task.METALS)return metalSigns(itemId(first),itemId(second));
        if(task()==Task.READ||task()==Task.ANNOTATE) {
            var lead=SurveyTable.lead(first);
            if(lead==null)return text("hint.invalid");
            var working=first.copy();
            var answer=SurveyTable.check(player,table,working,lead,task()==Task.ANNOTATE);
            if(!ItemStack.matches(working,first))tray.setItem(FIND,working);
            return answer;
        }
        var guide=ProspectorGuide.study(first,second);
        if(guide==null)return text("hint.invalid");
        var replacement=guide.replacement();
        if(!replacement.isEmpty()) {
            if(book(second)) {
                var filled=GuideDiscoveries.merge(replacement,SampleKnowledge.known(player));
                if(!filled.isEmpty())replacement=filled;
            }
            tray.setItem(REFERENCE,replacement);
        }
        return guide.line();
    }

    private Component bind(ServerPlayer owner,ItemStack source) {
        var filled=GuideDiscoveries.merge(source,SampleKnowledge.known(owner));
        if(filled.isEmpty())return text("current");
        tray.setItem(REFERENCE,filled);
        return text("recorded");
    }

    /** Resolve the task on the normal server menu tick. No callback can pay a later menu with a recycled ID. */
    @Override public void broadcastChanges() {
        if(pending!=null&&pending.ready()) {
            var work=pending;
            if(inventory.player instanceof ServerPlayer owner&&owner.containerMenu==this
                    &&!owner.hasDisconnected()&&!owner.isRemoved()&&stillValid(owner)
                    &&tray.getItem(RESULT).isEmpty()) {
                var result=ProspectorOrders.finish(owner,work);
                pending=result.retry();
                if(pending!=null) {
                    // Keep the same mineral and busy state until a terminal reply.
                    super.broadcastChanges();
                    return;
                }
                resume=result.resume();
                ordering.set(0);
                if(!result.chart().isEmpty()) {
                    tray.setItem(RESULT,result.chart());
                    // Escape can close the client before the server sees the close packet.
                    // Menu deltas are then ignored, but these absolute inventory updates still apply.
                    result.debits().forEach(owner.connection::send);
                }
                report(owner,result.line(),ORDER+work.index);
                return;
            }
            pending=null;
            resume=null;
            ordering.set(0);
        }
        super.broadcastChanges();
    }

    private void report(ServerPlayer owner,Component line,int button) {
        // Send the updated slots and progress field before their report.
        super.broadcastChanges();
        feedback=new Report(containerId,line,button);
        if(owner.connection!=null&&ServerPlayNetworking.canSend(owner,Report.TYPE))
            ServerPlayNetworking.send(owner,feedback);
    }

    @Override public boolean clickMenuButton(Player player,int button) {
        if(!(player instanceof ServerPlayer owner)||level==null||owner.isRemoved()||owner.hasDisconnected()
                ||owner.containerMenu!=this||pending!=null||!stillValid(owner)
                ||!getCarried().isEmpty())return false;
        Component line;
        if(button==STUDY) {
            cached=null;
            if(!canStudy())return false;
            long now=level.getGameTime();
            if(lastStudy!=Long.MIN_VALUE&&now>=lastStudy&&now-lastStudy<5)return false;
            lastStudy=now;
            line=study(owner);
        } else {
            if(button<ORDER||button>=ORDER+count()||!tray.getItem(RESULT).isEmpty())return false;
            line=ProspectorOrders.start(owner,table,button-ORDER,resume,job->{
                pending=job;
                ordering.set(job.index+1);
            });
            if(pending!=null) {
                super.broadcastChanges();
                return true;
            }
        }
        report(owner,line,button);
        return true;
    }

    static int destination(ItemStack stack,ItemStack first,ItemStack second){
        return destination(stack,first,second,Set.of());
    }
    private static int destination(ItemStack stack,ItemStack first,ItemStack second,Set<String> known){
        if(stack.isEmpty())return -1;
        if(book(stack)||stack.is(Items.FLINT))return second.isEmpty()?REFERENCE:-1;
        String sample=SampleCatalog.key(stack);
        if(first.isEmpty()) {
            if(sample!=null||chart(stack)||lens(stack)||ProspectorGuide.rock(stack)!=null
                    ||ProspectorGuide.canStudy(stack,second))return FIND;
            return -1;
        }
        // No identification by shift-clicking a possible partner against a hidden sample.
        if(!second.isEmpty()||ItemStack.isSameItemSameComponents(first,stack)||lens(first)||lens(stack))return -1;
        String present=SampleCatalog.key(first);
        if(sample!=null&&!known.contains(sample)||present!=null&&!known.contains(present))return -1;
        if(sample==null&&present==null&&ribNote(itemId(first),itemId(stack),known)!=null)return REFERENCE;
        if(metals(itemId(first),itemId(stack))||ProspectorGuide.canStudy(first,stack))return REFERENCE;
        return -1;
    }

    @Override public ItemStack quickMoveStack(Player player,int index) {
        if(index<0||index>=END||!stillValid(player))return ItemStack.EMPTY;
        var slot=getSlot(index);
        if(!slot.hasItem()||!slot.mayPickup(player))return ItemStack.EMPTY;
        var from=slot.getItem();
        var old=from.copy();
        if(index<INVENTORY) {
            if(!moveItemStackTo(from,INVENTORY,END,true))return ItemStack.EMPTY;
        } else {
            int dest=destination(from,tray.getItem(FIND),tray.getItem(REFERENCE),SampleKnowledge.known(player));
            if(dest<0||!moveItemStackTo(from,dest,dest+1,false))return ItemStack.EMPTY;
        }
        if(from.isEmpty())slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        if(from.getCount()==old.getCount())return ItemStack.EMPTY;
        slot.onTake(player,from);
        return old;
    }
}
