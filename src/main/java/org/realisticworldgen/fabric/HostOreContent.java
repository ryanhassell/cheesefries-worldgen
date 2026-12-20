package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.valueproviders.ConstantInt;
import net.minecraft.util.valueproviders.IntProvider;
import net.minecraft.util.valueproviders.UniformInt;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DropExperienceBlock;
import net.minecraft.world.level.block.RedStoneOreBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.realisticworldgen.planet.Deposits;
import org.realisticworldgen.planet.HostOreTable;
import org.realisticworldgen.planet.HostOres;
import org.realisticworldgen.planet.RockFamily;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** THE HOST ORES, REGISTERED (ORES-EVERY-ROCK OR-3). One block and one block item for every row of the generated
 *  {@link HostOreTable}: an ore laid in a rock geology puts it in (granite copper, serpentinite diamond, ...).
 *
 *  <p>Each is vanilla's stone ore of its kind with only the rock changed, as vanilla's deepslate ores are: the same strength
 *  (3.0/3.0), the same tool and drops (the loot tables and tags are data), the same class and experience ({@link #xp}), and the
 *  sound and map colour of the HOST rock. A stone ore's properties are copied whole ({@code ofFullCopy}), so redstone's lit
 *  state and light level come with it. Silk touch and pick-block give the block itself.
 *
 *  <p>The blocks are built when this class loads (the host rocks are static fields of their content classes, so the order of
 *  registration does not matter); {@link #register()} puts them in the registries once. Placers ask {@link HostOres} for an id
 *  and {@link #of(Deposits.Ore,Block)} for the block. */
public final class HostOreContent {
    private HostOreContent() {}
    private static Identifier id(String full) {return Identifier.parse(full);}

    private static final Map<String,Block> BY_ID=new LinkedHashMap<>();
    private static final Map<String,Block> HOST_OF=new LinkedHashMap<>();
    private static final Map<Deposits.Ore,Map<Block,Block>> OF=new EnumMap<>(Deposits.Ore.class);
    private static final Map<Block,Deposits.Ore> ORE_OF=new IdentityHashMap<>();
    /** The mod ores' blocks (tin, lead, ... opal), by id. They are not in {@link #BY_ID} (the original ores' host ores) but are in
     *  {@link #of} and {@link #oreOf}, since NO-3 gave each mod ore its Deposits.Ore. */
    private static final Map<String,Block> MOD_BY_ID=new LinkedHashMap<>();
    private static final Map<String,Block> MOD_HOST_OF=new LinkedHashMap<>();
    static {
        for(var ore:Deposits.Ore.values()) {
            var m=new IdentityHashMap<Block,Block>();OF.put(ore,m);
            if(!ore.isOriginal()) continue;      // NO-3: a mod ore has no stone or deepslate block; its pairs come from MOD_ROWS below
            var stone=vanilla(HostOres.stoneOre(ore));var deep=vanilla(HostOres.deepslateOre(ore));
            m.put(Blocks.STONE,stone);m.put(Blocks.DEEPSLATE,deep);ORE_OF.put(stone,ore);ORE_OF.put(deep,ore);
        }
        for(var row:HostOreTable.ROWS) {
            var host=host(row.hostBlockId());
            var block=create(row.ore(),row.blockId(),host);
            BY_ID.put(row.blockId(),block);HOST_OF.put(row.blockId(),host);
            OF.get(row.ore()).put(host,block);ORE_OF.put(block,row.ore());
        }
        var modOres=new LinkedHashMap<String,HostOreTable.ModOre>();
        for(var m:HostOreTable.MOD_ORES) modOres.put(m.ore(),m);
        for(var row:HostOreTable.MOD_ROWS) {
            var host=host(row.hostBlockId());
            var block=createMod(modOres.get(row.ore()),row.blockId(),host);
            MOD_BY_ID.put(row.blockId(),block);MOD_HOST_OF.put(row.blockId(),host);
            var ore=Deposits.Ore.byId(row.ore());
            OF.get(ore).put(host,block);ORE_OF.put(block,ore);     // NO-3: the mod ore's lookup, the table alone (the garnet stone row included)
        }
    }

    private static Block vanilla(String id) {return BuiltInRegistries.BLOCK.getValue(id(id));}

    /** The host rock block of a table row: the rocks of this mod are static fields of their content classes. */
    static Block host(String hostBlockId) {
        if(hostBlockId.startsWith("minecraft:")) return vanilla(hostBlockId);
        return switch(hostBlockId) {
            case "realistic_worldgen:serpentinite"->OphioliteContent.SERPENTINITE;
            case "realistic_worldgen:peridotite"->OphioliteContent.PERIDOTITE;
            case "realistic_worldgen:skarn"->SpeleoContent.SKARN;
            case "realistic_worldgen:quartzite"->TepuiContent.QUARTZITE;
            case "realistic_worldgen:karst"->SpeleoContent.KARST;
            case "realistic_worldgen:greisen"->GreisenContent.GREISEN;
            case "realistic_worldgen:jaspilite"->JaspiliteContent.JASPILITE;
            case "realistic_worldgen:laterite"->LateriteContent.LATERITE;
            default->RockContent.rock(RockFamily.valueOf(hostBlockId.substring("realistic_worldgen:".length()).toUpperCase(Locale.ROOT)));
        };
    }

    /** Vanilla's experience per ore (measured from the 26.3 jar): coal 0-2, lapis 2-5, diamond and emerald 3-7, the rest none. A mod
     *  ore reads mod_ores.tsv (gems 3-7 as diamond, metals none). */
    public static IntProvider xp(Deposits.Ore ore) {
        return switch(ore) {
            case COAL->UniformInt.of(0,2);
            case LAPIS->UniformInt.of(2,5);
            case DIAMOND,EMERALD->UniformInt.of(3,7);
            case IRON,COPPER,GOLD,REDSTONE->ConstantInt.of(0);
            default->{      // a mod ore: mod_ores.tsv's experience
                var m=org.realisticworldgen.planet.ModOres.of(ore);
                yield m==null||m.xpMax()==0?ConstantInt.of(0):UniformInt.of(m.xpMin(),m.xpMax());
            }
        };
    }

    private static Block create(Deposits.Ore ore,String blockId,Block host) {
        var state=host.defaultBlockState();
        var props=BlockBehaviour.Properties.ofFullCopy(vanilla(HostOres.stoneOre(ore)))
                .setId(ResourceKey.create(Registries.BLOCK,id(blockId)))
                .sound(state.getSounds().orElseThrow()).mapColor(state.getMapColor(EmptyBlockGetter.INSTANCE,BlockPos.ZERO));
        return ore==Deposits.Ore.REDSTONE?new RedStoneOreBlock(UniformInt.of(1,5),props):new DropExperienceBlock(xp(ore),props);
    }

    /** A mod ore block (NO-2): the parent's stone ore (iron_ore for metals, diamond_ore for gems) with the host's sound and map colour, as {@link #create}
     *  does for the originals, plus the ore's own experience and light (mod_ores.tsv). */
    private static Block createMod(HostOreTable.ModOre mod,String blockId,Block host) {
        var state=host.defaultBlockState();
        var props=BlockBehaviour.Properties.ofFullCopy(vanilla("minecraft:"+mod.parent()+"_ore"))
                .setId(ResourceKey.create(Registries.BLOCK,id(blockId)))
                .sound(state.getSounds().orElseThrow()).mapColor(state.getMapColor(EmptyBlockGetter.INSTANCE,BlockPos.ZERO));
        if(mod.light()>0) {var level=mod.light();props=props.lightLevel(s->level);}
        return new DropExperienceBlock(mod.xpMax()==0?ConstantInt.of(0):UniformInt.of(mod.xpMin(),mod.xpMax()),props);
    }

    /** A mod ore block (NO-2) by id, or null. */
    public static Block modBlock(String blockId) {return MOD_BY_ID.get(blockId);}
    /** Every mod ore block, by id, in table order. */
    public static Map<String,Block> modBlocks() {return Collections.unmodifiableMap(MOD_BY_ID);}
    /** The rock block a mod ore stands in. */
    public static Block modHostOf(String blockId) {return MOD_HOST_OF.get(blockId);}
    /** Whether this block is one of the mod ores (tin, lead, ... opal). */
    public static boolean isModOre(Block block) {return MOD_BY_ID.containsValue(block);}

    /** The block with this id (a table pair), or null. */
    public static Block block(String blockId) {return BY_ID.get(blockId);}
    /** Every host ore block, by id, in table order. */
    public static Map<String,Block> all() {return Collections.unmodifiableMap(BY_ID);}
    /** The rock block a host ore stands in. */
    public static Block hostOf(String blockId) {return HOST_OF.get(blockId);}

    /** The block that holds {@code ore} in the rock block {@code replaced}: vanilla's stone and deepslate ores for those two, the
     *  host ore for a table pair, null for any other rock (the ore is not laid). The same answer as {@link HostOres#id}. */
    public static Block of(Deposits.Ore ore,Block replaced) {return OF.get(ore).get(replaced);}
    /** The ore a block is (vanilla's stone and deepslate ores and the host ores), else null. */
    public static Deposits.Ore oreOf(Block block) {return ORE_OF.get(block);}

    /** The vanilla item a creative tab lists the ore's host ores after: the deepslate ore, the last of vanilla's pair. */
    public static Item anchor(Deposits.Ore ore) {return vanilla(HostOres.deepslateOre(ore)).asItem();}
    /** The ore's host ore items in table order, as the tab lists them. */
    public static List<Item> items(Deposits.Ore ore) {
        var out=new ArrayList<Item>();
        for(var row:HostOreTable.ROWS) if(row.ore()==ore) out.add(BY_ID.get(row.blockId()).asItem());
        return out;
    }

    /** Called from WorldgenContent.register so the in-memory tests, which have no mixins, register the same way the game does. */
    public static void register() {
        for(var e:BY_ID.entrySet()) {
            var key=id(e.getKey());
            Registry.register(BuiltInRegistries.BLOCK,key,e.getValue());
            var item=new BlockItem(e.getValue(),new Item.Properties().setId(ResourceKey.create(Registries.ITEM,key)).useBlockDescriptionPrefix());
            Registry.register(BuiltInRegistries.ITEM,key,item);item.registerBlocks(Item.BY_BLOCK,item);
        }
        for(var e:MOD_BY_ID.entrySet()) {
            var key=id(e.getKey());
            Registry.register(BuiltInRegistries.BLOCK,key,e.getValue());
            var item=new BlockItem(e.getValue(),new Item.Properties().setId(ResourceKey.create(Registries.ITEM,key)).useBlockDescriptionPrefix());
            Registry.register(BuiltInRegistries.ITEM,key,item);item.registerBlocks(Item.BY_BLOCK,item);
        }
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            for(var ore:Deposits.Ore.values()) {
                var items=items(ore);
                if(!items.isEmpty()) entries.insertAfter(anchor(ore),items.toArray(new Item[0]));
            }
            for(var m:HostOreTable.MOD_ORES) {      // after the parent's deepslate ore, as the originals
                var items=new ArrayList<Item>();
                for(var row:HostOreTable.MOD_ROWS) if(row.ore().equals(m.ore())) items.add(MOD_BY_ID.get(row.blockId()).asItem());
                if(!items.isEmpty()) entries.insertAfter(vanilla("minecraft:deepslate_"+m.parent()+"_ore").asItem(),items.toArray(new Item[0]));
            }
        });
    }
}
