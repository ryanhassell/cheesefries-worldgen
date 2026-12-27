package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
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
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.level.Level;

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
    private long lastStudy=Long.MIN_VALUE;
    private Report feedback;
    private Task cached;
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
    }

    @Override public boolean stillValid(Player player) {
        return !closed&&inventory.player==player&&player.isAlive()&&!player.isSpectator()
                &&(level==null||level==player.level()&&level.isLoaded(table)
                    &&stillValid(access,player,ProspectorContent.TABLE));
    }

    @Override public void removed(Player player) {
        if(closed||player!=inventory.player)return;
        closed=true;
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
    public boolean canBuy(int i){
        return !closed&&getCarried().isEmpty()&&tray.getItem(RESULT).isEmpty()&&afford(i);
    }

    private enum Task { EMPTY, SECOND, INVALID, ROCK, LENS, GUIDE, RECORD, TEST, READ, ANNOTATE, COMPARE }
    private static boolean book(ItemStack stack) {
        return stack.is(Items.BOOK)||ProspectorGuide.marked(stack);
    }
    private static boolean lens(ItemStack stack){return stack.getItem() instanceof HandLensItem;}
    private static boolean chart(ItemStack stack){return SurveyTable.lead(stack)!=null;}

    private Task classify() {
        var first=tray.getItem(FIND);
        var second=tray.getItem(REFERENCE);
        if(first.isEmpty())return second.isEmpty()?Task.EMPTY:Task.SECOND;
        if(chart(first))return second.isEmpty()?Task.READ:lens(second)?Task.ANNOTATE:Task.INVALID;
        if(lens(first)&&chart(second))return Task.COMPARE;
        if(!ProspectorGuide.canStudy(first,second)){
            if(second.isEmpty()&&lens(first))return Task.LENS;
            if(second.isEmpty()&&ProspectorGuide.rock(first)!=null)return Task.ROCK;
            return Task.INVALID;
        }
        if(book(second))return Task.RECORD;
        return second.isEmpty()?Task.GUIDE:Task.TEST;
    }
    // Classify on a slot change. No guide decoding or geology work in a draw loop.
    private Task task(){return cached==null?(cached=classify()):cached;}
    public boolean canStudy(){
        return !closed&&getCarried().isEmpty()&&switch(task()) {
            case EMPTY,SECOND,INVALID,ROCK,LENS -> false;
            default -> true;
        };
    }
    public Component action(){
        return text("act."+switch(task()){
            case RECORD -> "record";
            case COMPARE,TEST -> "compare";
            case READ -> "check";
            case ANNOTATE -> "write";
            default -> "study";
        });
    }
    public Component hint(){
        return feedback==null?instructions():feedback.line;
    }
    // Keep study results while browsing. A late reply for a different mineral must not
    // look like a rejection of the newly selected chart.
    public Component hint(int selected) {
        if(!getCarried().isEmpty())return text("hint.cursor");
        if(feedback!=null&&!feedback.appliesTo(selected)&&tray.getItem(RESULT).isEmpty())return instructions();
        return hint();
    }
    private Component instructions() {
        return text("hint."+task().name().toLowerCase(java.util.Locale.ROOT));
    }

    private Component study(ServerPlayer player) {
        var first=tray.getItem(FIND);
        var second=tray.getItem(REFERENCE);
        if(task()==Task.READ||task()==Task.ANNOTATE) {
            var lead=SurveyTable.lead(first);
            if(lead==null)return text("hint.invalid");
            var working=first.copy();
            var answer=SurveyTable.check(player,table,working,lead,task()==Task.ANNOTATE);
            if(!ItemStack.matches(working,first))tray.setItem(FIND,working);
            return answer;
        }
        if(task()==Task.COMPARE) {
            var data=level.dimension()==Level.OVERWORLD&&level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator
                    ? MapItem.getSavedData(second,level):null;
            return PanChart.compare(first,second,SurveyTable.lead(second),data);
        }
        var guide=ProspectorGuide.study(first,second);
        if(guide==null)return text("hint.invalid");
        if(!guide.replacement().isEmpty())tray.setItem(REFERENCE,guide.replacement());
        return guide.line();
    }

    @Override public boolean clickMenuButton(Player player,int button) {
        if(!(player instanceof ServerPlayer owner)||level==null||owner.containerMenu!=this||!stillValid(owner)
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
            var order=ProspectorOrders.order(owner,table,button-ORDER);
            if(!order.chart().isEmpty())tray.setItem(RESULT,order.chart());
            line=order.line();
        }
        // Send any changed item before its report. A later edit clears that report.
        broadcastChanges();
        feedback=new Report(containerId,line,button);
        if(owner.connection!=null&&ServerPlayNetworking.canSend(owner,Report.TYPE))
            ServerPlayNetworking.send(owner,feedback);
        return true;
    }

    static int destination(ItemStack stack,ItemStack first,ItemStack second){
        if(stack.isEmpty())return -1;
        if(book(stack))return second.isEmpty()?REFERENCE:-1;
        if(first.isEmpty()) {
            if(chart(stack)||lens(stack)||ProspectorGuide.rock(stack)!=null||ProspectorGuide.canStudy(stack,second))return FIND;
            return -1;
        }
        // A stack of ore belongs in one socket even if vanilla repeats the shift click.
        if(!second.isEmpty()||ItemStack.isSameItemSameComponents(first,stack))return -1;
        if((lens(first)&&chart(stack))||(chart(first)&&lens(stack))||ProspectorGuide.canStudy(first,stack))
            return REFERENCE;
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
            int dest=destination(from,tray.getItem(FIND),tray.getItem(REFERENCE));
            if(dest<0||!moveItemStackTo(from,dest,dest+1,false))return ItemStack.EMPTY;
        }
        if(from.isEmpty())slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        if(from.getCount()==old.getCount())return ItemStack.EMPTY;
        slot.onTake(player,from);
        return old;
    }
}
