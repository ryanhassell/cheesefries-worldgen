package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.network.Filterable;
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

    /** These are the items a player can carry. They have no survey district or chart order. */
    enum Supplement {
        RAW_CHROMITE("raw_chromite","item",RealisticWorldgen.ID+":peridotite"),
        MANGANESE_NODULE("manganese_nodule","block","minecraft:clay","minecraft:gravel"),
        SALTPETER("saltpeter","item",RealisticWorldgen.ID+":limestone",RealisticWorldgen.ID+":karst"),
        // Examples of rock beneath a brushable seam. Neither predicts a find on its own.
        AMBER("amber","item","minecraft:stone",RealisticWorldgen.ID+":shale"),
        PENTLANDITE("pentlandite","item",RealisticWorldgen.ID+":gabbro"),
        ILMENITE("ilmenite","item",RealisticWorldgen.ID+":anorthosite"),
        APATITE("apatite","item",RealisticWorldgen.ID+":phosphorite"),
        SCHEELITE("scheelite","item",RealisticWorldgen.ID+":skarn"),
        COBALTITE("cobaltite","item",RealisticWorldgen.ID+":mica_schist"),
        GRAPHITE("graphite","item",RealisticWorldgen.ID+":mica_schist"),
        KYANITE("kyanite","item",RealisticWorldgen.ID+":mica_schist"),
        BARITE("barite","item",RealisticWorldgen.ID+":dolostone"),
        CELESTINE("celestine","item",RealisticWorldgen.ID+":dolostone"),
        RHODOCHROSITE("rhodochrosite","item",RealisticWorldgen.ID+":dolostone"),
        PYROLUSITE("pyrolusite","item",RealisticWorldgen.ID+":dolostone"),
        MAGNESITE("magnesite","item",RealisticWorldgen.ID+":dunite"),
        ZIRCON("zircon","item","minecraft:sandstone"),
        MONAZITE("monazite","item","minecraft:sandstone"),
        MOLYBDENITE("molybdenite","item","minecraft:granite"),
        BISMUTHINITE("bismuthinite","item","minecraft:granite"),
        TOPAZ("topaz","item",RealisticWorldgen.ID+":rhyolite"),
        SPODUMENE("spodumene","item",RealisticWorldgen.ID+":granitic_pegmatite"),
        COLUMBITE("columbite","item",RealisticWorldgen.ID+":granitic_pegmatite"),
        TOURMALINE("tourmaline","item",RealisticWorldgen.ID+":granitic_pegmatite");

        final Identifier item;
        final String title;
        final List<Identifier> hosts;
        Supplement(String path,String kind,String... examples) {
            item=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);
            title=kind+"."+RealisticWorldgen.ID+"."+path;
            hosts=java.util.Arrays.stream(examples).map(Identifier::parse).toList();
        }
        String key() {return "field."+item.getPath();}
        Component nameLabel() {return Component.translatable(title);}
        Component hint() {return text("hint."+item.getPath());}
        Component page(boolean matched) {
            return nameLabel().copy().withStyle(ChatFormatting.DARK_GREEN).append("\n\n")
                    .append(text("find."+item.getPath()).copy().withStyle(ChatFormatting.BLACK)).append("\n\n")
                    .append(matched?text("study."+item.getPath()).copy().withStyle(ChatFormatting.DARK_BLUE)
                            :text("bring",hint()).copy().withStyle(ChatFormatting.DARK_RED));
        }
    }
    static final List<Supplement> FINDS=List.of(Supplement.values());

    static Supplement specimen(ItemStack stack) {
        if(stack.isEmpty()) return null;
        var id=BuiltInRegistries.ITEM.getKey(stack.getItem());
        for(var f:FINDS) if(f.item.equals(id)) return f;
        return null;
    }

    private static Identifier blockId(ItemStack stack) {
        return stack.getItem() instanceof BlockItem block?BuiltInRegistries.BLOCK.getKey(block.getBlock()):null;
    }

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
        if(fieldRock(id)) return id;
        for(var e:ALL) if(e.hosts.contains(id)) return id;
        return null;
    }

    // Standalone host notes describe the stone, including a placed or traded specimen.
    // Skarn already has chart, edge and guide comparisons. Keep those paths intact.
    static boolean fieldRock(Identifier id) {
        return id!=null&&RealisticWorldgen.ID.equals(id.getNamespace())&&switch(id.getPath()) {
            case "gabbro","anorthosite","phosphorite","mica_schist","dolostone",
                    "dunite","rhyolite","granitic_pegmatite" -> true;
            default -> false;
        };
    }

    static Component rockNote(Identifier id) {
        return fieldRock(id)?text("rock."+id.getPath()):null;
    }

    /** Stable ore IDs and separate field flags only. Keep the original edition until a find is added. */
    record Collection(EnumSet<Entry> samples,EnumSet<Entry> matched,
                      EnumSet<Supplement> finds,EnumSet<Supplement> compared,Set<String> other) {
        Collection() {this(EnumSet.noneOf(Entry.class),EnumSet.noneOf(Entry.class),
                EnumSet.noneOf(Supplement.class),EnumSet.noneOf(Supplement.class),new TreeSet<>());}
        boolean empty() {return samples.isEmpty()&&finds.isEmpty()&&other.isEmpty();}
        // Only add reference pages. Identifying a mineral never earns a host match or survey.
        boolean include(Set<String> known) {
            int before=samples.size()+finds.size()+other.size();
            for(String key:known) {
                if(!SampleCatalog.ids().contains(key)) continue;
                var entry=ALL.stream().filter(e->e.ore.id().equals(key)).findFirst();
                if(entry.isPresent()) {samples.add(entry.get());continue;}
                var find=FINDS.stream().filter(f->f.item.getPath().equals(key)).findFirst();
                if(find.isPresent()) finds.add(find.get());
                else other.add(key);
            }
            return before!=samples.size()+finds.size()+other.size();
        }
        int matches() {return matched.size()+compared.size();}
        boolean accepts(Identifier host) {
            for(var f:finds) if(f.hosts.contains(host)) return true;
            return false;
        }
        int pairs() {
            int count=0;
            for(var pair:PAIRS) if(pair.ready(matched)) count++;
            return count;
        }
        CompoundTag tag() {
            var t=new CompoundTag();
            for(var e:samples) t.putBoolean(e.ore.id(),matched.contains(e));
            for(var f:finds) t.putBoolean(f.key(),compared.contains(f));
            for(String key:other) t.putBoolean("tested."+key,true);
            return t;
        }
        WrittenBookContent book(int generation) {
            var pages=new ArrayList<Filterable<Component>>();
            if(!other.isEmpty()) pages.add(Filterable.passThrough(text("tested_index",
                    Integer.toString(samples.size()),Integer.toString(matched.size()),Integer.toString(pairs()),
                    Integer.toString(finds.size()),Integer.toString(compared.size()),Integer.toString(other.size()))));
            else pages.add(Filterable.passThrough(finds.isEmpty()
                    ?text("intro",Integer.toString(samples.size()),Integer.toString(matched.size()),Integer.toString(pairs()))
                    :text("expanded",Integer.toString(samples.size()),Integer.toString(matched.size()),
                            Integer.toString(pairs()),Integer.toString(finds.size()),Integer.toString(compared.size()))));
            for(var e:samples) pages.add(Filterable.passThrough(e.page(matched.contains(e))));
            for(var pair:PAIRS) if(pair.ready(matched)) pages.add(Filterable.passThrough(pair.page()));
            for(var f:finds) pages.add(Filterable.passThrough(f.page(compared.contains(f))));
            if(!other.isEmpty()) {
                // Uncharted finds such as bauxite, peridot and uranium have no host checklist.
                var keys=List.copyOf(other);
                for(int start=0;start<keys.size();start+=8) {
                    var list=text("tested").copy().withStyle(ChatFormatting.DARK_GREEN);
                    for(String key:keys.subList(start,Math.min(start+8,keys.size())))
                        list.append("\n").append(SampleCatalog.name(key).copy().withStyle(ChatFormatting.BLACK));
                    pages.add(Filterable.passThrough(list));
                }
            }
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
        for(var f:FINDS) {
            var flag=raw.getBoolean(f.key());
            if(flag.isEmpty()) continue;
            found.finds.add(f);
            if(flag.get()) found.compared.add(f);
        }
        for(String key:SampleCatalog.ids())
            if(raw.getBooleanOr("tested."+key,false)) found.include(Set.of(key));
        // Even a marked book must be our exact edition. Never rewrite player pages or a newer format.
        if(found.empty()||!raw.equals(found.tag())||!pages.equals(found.book(pages.generation()))) return null;
        return found;
    }

    record Result(Component line,ItemStack replacement) {}
    static Result say(String key,Object... args) {return new Result(text(key,args),ItemStack.EMPTY);}

    // Item identity only. No observation, survey, origin claim or item consumption.
    static Result recordFind(Supplement find,ItemStack off) {
        if(off.isEmpty()) return say("sample",find.nameLabel(),find.hint());
        var host=blockId(off);
        if(host!=null) return find.hosts.contains(host)
                ?say("fits_find",find.nameLabel(),Component.translatable(off.getItem().getDescriptionId()))
                :say("other",find.hint());
        var guide=read(off);
        if(guide==null) return say("single");
        if(!guide.finds.add(find)) return guide.compared.contains(find)?say("known",find.nameLabel())
                :say("pending",find.nameLabel(),find.hint());
        return new Result(text("added",find.nameLabel(),find.hint()),guide.write(off));
    }

    // Some supports, like clay and gravel, are not generic hosts or chart samples. In a
    // guide comparison require the corresponding page. examine() verifies the entire book.
    static Identifier additionalHost(ItemStack main,ItemStack book) {
        var id=blockId(main);
        if(id==null||!marked(book)) return null;
        var flags=book.get(DataComponents.CUSTOM_DATA).copyTag().getCompoundOrEmpty(TAG);
        for(var f:FINDS) if(f.hosts.contains(id)&&flags.getBoolean(f.key()).isPresent()) return id;
        return null;
    }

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
        if(host==null||guide.empty()) return say("first");
        int old=guide.matches(),pairs=guide.pairs();
        boolean familiar=false;
        for(var e:guide.samples) if(e.hosts.contains(host)) {
            familiar=true;
            guide.matched.add(e);
        }
        for(var f:guide.finds) if(f.hosts.contains(host)) {
            familiar=true;
            guide.compared.add(f);
        }
        if(!familiar) return say("absent");
        if(guide.matches()==old) return say("done");
        return new Result(text(guide.pairs()>pairs?"paired":"matched",guide.matches()-old),guide.write(off));
    }

    // These checks recognize evidence saved on older lenses. Only a physical
    // specimen can be tested. Observations never supply pages or chart orders.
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

    private record Study(Entry entry,Supplement find,Identifier host) {}

    // Both UI eligibility and server-side study use this dispatch. Never build pages during
    // menu redraws. A marker is only a hint until read() verifies the exact edition.
    private static Study plan(ItemStack main,ItemStack off) {
        if(main.isEmpty()||main.is(Items.FILLED_MAP)||main.is(Items.COMPASS)) return null;
        boolean book=off.is(Items.BOOK)||marked(off);
        if(main.getItem() instanceof HandLensItem||off.getItem() instanceof HandLensItem) return null;
        var find=specimen(main);
        var entry=find==null?sample(main):null;
        if(find!=null||entry!=null) {
            if(!book&&!off.isEmpty()&&rock(off)==null) {
                var id=blockId(off);
                if(find==null||id==null||FINDS.stream().noneMatch(f->f.hosts.contains(id))) return null;
            }
            return new Study(entry,find,null);
        }
        if(!marked(off)) return null;
        var host=rock(main);
        if(host==null) host=additionalHost(main,off);
        return host==null?null:new Study(null,null,host);
    }

    static boolean canStudy(ItemStack main,ItemStack off) {return plan(main,off)!=null;}

    /** Slot zero is retained. Only a nonempty replacement goes into slot one. Null leaves the
     * inputs for other activities, including charts. No player, level or menu state is read. */
    static Result study(ItemStack main,ItemStack off) {
        var plan=plan(main,off);
        if(plan==null) return null;
        if(plan.find!=null) return recordFind(plan.find,off);
        return examine(plan.entry,plan.host,off);
    }
}
