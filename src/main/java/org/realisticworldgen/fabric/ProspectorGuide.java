package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.WrittenBookContent;
import org.realisticworldgen.fabric.FieldSurvey.Clue;
import org.realisticworldgen.planet.Deposits.Ore;

/** A reference collection, kept entirely in one vanilla book. No specimen proves its origin. */
final class ProspectorGuide {
    private ProspectorGuide() {}
    static final String TAG=RealisticWorldgen.ID+":prospector_guide_v1";
    static final String KEY="guide."+RealisticWorldgen.ID+".";
    private static final String TITLE="Prospector's Guide",AUTHOR="Village Prospector";

    // Selected examples of actual ore hosts. Do not infer every body from the generic host table:
    // e.g. fluorite's calcite is gangue, and visible redstone stockworks are in cinnabar.
    enum Entry {
        COAL(Ore.COAL,"shale","minecraft:sandstone"),
        IRON(Ore.IRON,"jaspilite","quartzite","laterite","skarn"),
        COPPER(Ore.COPPER,"minecraft:diorite","skarn"),
        TIN(Ore.TIN,"greisen"),
        LEAD(Ore.LEAD,"limestone","karst","skarn"),
        ZINC(Ore.ZINC,"limestone","karst","skarn"),
        REDSTONE(Ore.REDSTONE,"minecraft:cinnabar"),
        FLUORITE(Ore.FLUORITE,"minecraft:granite","limestone"),
        LAPIS(Ore.LAPIS,"marble"),
        SILVER(Ore.SILVER,"minecraft:calcite"),
        GOLD(Ore.GOLD,"minecraft:calcite"),
        PLATINUM(Ore.PLATINUM,"peridotite","serpentinite"),
        GARNET(Ore.GARNET,"gneiss"),
        JADE(Ore.JADE,"serpentinite"),
        OPAL(Ore.OPAL,"minecraft:sandstone","minecraft:red_sandstone"),
        EMERALD(Ore.EMERALD,"gneiss","minecraft:granite","marble","slate","serpentinite"),
        DIAMOND(Ore.DIAMOND,"serpentinite"),
        RUBY(Ore.RUBY,"marble"),
        SAPPHIRE(Ore.SAPPHIRE,"minecraft:basalt","minecraft:smooth_basalt");

        final Ore ore;
        final List<Identifier> hosts;
        Entry(Ore ore,String... examples) {
            this.ore=ore;
            var ids=new ArrayList<Identifier>();
            for(String name:examples) ids.add(name.contains(":")?Identifier.parse(name)
                    :Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,name));
            hosts=List.copyOf(ids);
        }
        Component nameLabel() {return ProspectingMap.mineral(ore);}
        Component hint() {return text("hint."+ore.id());}
        Component page(boolean matched) {
            return nameLabel().copy().withStyle(ChatFormatting.DARK_GREEN).append("\n\n")
                    .append(text("field."+ore.id()).copy().withStyle(ChatFormatting.BLACK)).append("\n\n")
                    .append(matched?text("match."+ore.id()).copy().withStyle(ChatFormatting.DARK_BLUE)
                            :text("bring",hint()).copy().withStyle(ChatFormatting.DARK_RED));
        }
    }
    static final List<Entry> ALL=List.of(Entry.values());

    record Pair(Entry first,Entry second) {
        boolean ready(EnumSet<Entry> matched) {return matched.contains(first)&&matched.contains(second);}
        Component page() {return text("pair."+first.ore.id());}
    }
    static final List<Pair> PAIRS=List.of(new Pair(Entry.GOLD,Entry.SILVER),new Pair(Entry.LEAD,Entry.ZINC),
            new Pair(Entry.RUBY,Entry.SAPPHIRE),new Pair(Entry.PLATINUM,Entry.JADE),
            new Pair(Entry.GARNET,Entry.DIAMOND),new Pair(Entry.IRON,Entry.COPPER));

    static Component text(String key,Object... args) {return Component.translatable(KEY+key,args);}

    static Entry sample(ItemStack stack) {
        if(stack.isEmpty()) return null;
        var item=stack.getItem();
        if(item==Items.BRICK) return StreakTesting.sample(stack);
        if(item==Items.REDSTONE) return Entry.REDSTONE; // Dust is also a placeable wire BlockItem.
        if(item instanceof BlockItem block) {
            var drip=FieldSurvey.Clue.drip(block.getBlock());
            var ore=drip==null?HostOreContent.oreOf(block.getBlock()):drip.ore;
            if(ore!=null) for(var e:ALL) if(e.ore==ore) return e;
            return null;
        }
        if(item==Items.COAL) return Entry.COAL;
        if(item==Items.RAW_IRON||item==Items.IRON_NUGGET) return Entry.IRON;
        if(item==Items.RAW_COPPER||item==Items.COPPER_NUGGET) return Entry.COPPER;
        if(item==Items.LAPIS_LAZULI) return Entry.LAPIS;
        if(item==Items.RAW_GOLD||item==Items.GOLD_NUGGET||item==GoldPanContent.GOLD_FLAKE) return Entry.GOLD;
        if(item==Items.EMERALD) return Entry.EMERALD;
        if(item==Items.DIAMOND) return Entry.DIAMOND;
        if(item==NewOreItems.RAW_TIN||item==NewOreItems.TIN_NUGGET) return Entry.TIN;
        if(item==NewOreItems.RAW_LEAD||item==NewOreItems.LEAD_NUGGET) return Entry.LEAD;
        if(item==NewOreItems.RAW_ZINC||item==NewOreItems.ZINC_NUGGET) return Entry.ZINC;
        if(item==NewOreItems.RAW_SILVER||item==NewOreItems.SILVER_NUGGET) return Entry.SILVER;
        if(item==NewOreItems.RAW_PLATINUM||item==NewOreItems.PLATINUM_NUGGET) return Entry.PLATINUM;
        if(item==NewOreItems.FLUORITE) return Entry.FLUORITE;
        if(item==NewOreItems.GARNET) return Entry.GARNET;
        if(item==NewOreItems.JADE) return Entry.JADE;
        if(item==NewOreItems.OPAL) return Entry.OPAL;
        if(item==NewOreItems.RUBY) return Entry.RUBY;
        return item==NewOreItems.SAPPHIRE?Entry.SAPPHIRE:null;
    }

    static Identifier rock(ItemStack stack) {
        if(!(stack.getItem() instanceof BlockItem block)) return null;
        var id=BuiltInRegistries.BLOCK.getKey(block.getBlock());
        for(var e:ALL) if(e.hosts.contains(id)) return id;
        return null;
    }

    /** Stable ore IDs only. No coordinates, name strings, player IDs, or copies of submitted stacks. */
    record Collection(EnumSet<Entry> samples,EnumSet<Entry> matched) {
        Collection() {this(EnumSet.noneOf(Entry.class),EnumSet.noneOf(Entry.class));}
        int pairs() {
            int count=0;
            for(var pair:PAIRS) if(pair.ready(matched)) count++;
            return count;
        }
        CompoundTag tag() {
            var t=new CompoundTag();
            for(var e:samples) t.putBoolean(e.ore.id(),matched.contains(e));
            return t;
        }
        WrittenBookContent book(int generation) {
            var pages=new ArrayList<Filterable<Component>>();
            pages.add(Filterable.passThrough(text("intro",Integer.toString(samples.size()),
                    Integer.toString(matched.size()),Integer.toString(pairs()))));
            for(var e:samples) pages.add(Filterable.passThrough(e.page(matched.contains(e))));
            for(var pair:PAIRS) if(pair.ready(matched)) pages.add(Filterable.passThrough(pair.page()));
            return new WrittenBookContent(Filterable.passThrough(TITLE),AUTHOR,generation,List.copyOf(pages),true);
        }
        ItemStack write(ItemStack source) {
            var out=source.is(Items.BOOK)?new ItemStack(Items.WRITTEN_BOOK):source.copy();
            var old=source.get(DataComponents.WRITTEN_BOOK_CONTENT);
            out.set(DataComponents.WRITTEN_BOOK_CONTENT,book(old==null?0:old.generation()));
            CustomData.update(DataComponents.CUSTOM_DATA,out,data->data.put(TAG,tag()));
            return out;
        }
    }

    static boolean marked(ItemStack stack) {
        if(!stack.is(Items.WRITTEN_BOOK)) return false;
        var data=stack.get(DataComponents.CUSTOM_DATA);
        return data!=null&&data.copyTag().contains(TAG);
    }

    static Collection read(ItemStack stack) {
        if(stack.getCount()!=1) return null;
        if(stack.is(Items.BOOK)&&stack.getComponentsPatch().isEmpty()) return new Collection();
        if(!marked(stack)) return null;
        var pages=stack.get(DataComponents.WRITTEN_BOOK_CONTENT);
        if(pages==null) return null;
        var raw=stack.get(DataComponents.CUSTOM_DATA).copyTag().getCompoundOrEmpty(TAG);
        var found=new Collection();
        for(var e:ALL) {
            var flag=raw.getBoolean(e.ore.id());
            if(flag.isEmpty()) continue;
            found.samples.add(e);
            if(flag.get()) found.matched.add(e);
        }
        // Even a marked book must be our exact edition. Never rewrite player pages or a newer format.
        if(found.samples.isEmpty()||!raw.equals(found.tag())||!pages.equals(found.book(pages.generation()))) return null;
        return found;
    }

    record Result(Component line,ItemStack replacement) {}
    static Result say(String key,Object... args) {return new Result(text(key,args),ItemStack.EMPTY);}

    static Result examine(Entry entry,Identifier host,ItemStack off) {
        if(entry!=null&&!off.is(Items.BOOK)&&!marked(off)) {
            var candidate=rock(off);
            if(candidate==null) return say("sample",entry.nameLabel(),entry.hint());
            if(!entry.hosts.contains(candidate)) return say("other",entry.hint());
            return say("fit",entry.nameLabel(),Component.translatable(off.getItem().getDescriptionId()));
        }
        var guide=read(off);
        if(guide==null) return say("single");
        if(entry!=null) {
            if(!guide.samples.add(entry)) return guide.matched.contains(entry)?say("known",entry.nameLabel())
                    :say("pending",entry.nameLabel(),entry.hint());
            return new Result(text("added",entry.nameLabel(),entry.hint()),guide.write(off));
        }
        if(host==null||guide.samples.isEmpty()) return say("first");
        int old=guide.matched.size(),pairs=guide.pairs();
        boolean familiar=false;
        for(var e:guide.samples) if(e.hosts.contains(host)) {
            familiar=true;
            guide.matched.add(e);
        }
        if(!familiar) return say("absent");
        if(guide.matched.size()==old) return say("done");
        return new Result(text(guide.pairs()>pairs?"paired":"matched",guide.matched.size()-old),guide.write(off));
    }

    // A pair of observations can teach a guide page. It is never a specimen for a
    // chart order or a substitute for the host rock. FieldSurvey.read checks spacing.
    static Entry riverEntry(FieldSurvey.Notes notes) {
        if(notes==null||!notes.river()||notes.first().clue().ore!=notes.second().clue().ore) return null;
        return switch(notes.first().clue().ore) {
            case TIN -> Entry.TIN;
            case SILVER -> Entry.SILVER;
            case PLATINUM -> Entry.PLATINUM;
            default -> null;
        };
    }

    // Garden flowers can teach the pattern too. Only a second, diagnostic
    // weathering sign resolves the page, never the origin of either sign.
    static Entry flowerEntry(FieldSurvey.Notes notes) {
        if(notes==null||notes.second()==null) return null;
        var flower=notes.first().clue();
        var stain=notes.second().clue();
        if(stain.kind==FieldSurvey.Kind.FLOWER) {
            flower=notes.second().clue();
            stain=notes.first().clue();
        }
        if(flower==Clue.FLOWER&&stain==Clue.STAIN) return Entry.COPPER;
        if(flower!=Clue.VIOLET) return null;
        return switch(stain) {
            case CUBIC -> Entry.LEAD;
            case SPONGY -> Entry.ZINC;
            default -> null;
        };
    }

    /** Called after the ordinary map check. Return the same disposition on both logical sides. */
    static boolean use(ItemStack main,Player player,InteractionHand hand) {
        if(hand!=InteractionHand.MAIN_HAND) return false;
        Entry entry;
        boolean flower=false;
        if(main.getItem() instanceof HandLensItem) {
            if(player==null||player.isShiftKeyDown()||player.isSpectator()) return false;
            var book=player.getOffhandItem();
            if(!book.is(Items.BOOK)&&!marked(book)) return false;
            var notes=FieldSurvey.read(main);
            entry=flowerEntry(notes);
            flower=entry!=null;
            if(!flower) entry=riverEntry(notes);
            if(entry==null) return false;
        } else entry=sample(main);
        var host=entry==null?rock(main):null;
        if(entry==null&&(host==null||player==null||!marked(player.getOffhandItem()))) return false;
        if(player instanceof ServerPlayer server&&!server.isSpectator()&&!server.getCooldowns().isOnCooldown(main)) {
            var result=examine(entry,host,server.getOffhandItem());
            if(!result.replacement.isEmpty()) server.setItemInHand(InteractionHand.OFF_HAND,result.replacement);
            server.sendOverlayMessage(flower&&!result.replacement.isEmpty()
                    ?text("suggests",entry.nameLabel(),entry.hint()):result.line);
            server.getCooldowns().addCooldown(main,8);
        }
        return true;
    }
}
