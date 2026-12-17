package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.realisticworldgen.planet.RockFamily;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** THE MOSS-TOPPED BLOCKS (LAND BOULDERS LB-6a, design BOULDERS.md 6.4). One full cube per boulder rock: vanilla moss on top and a side
 *  tile whose moss drips down past the top edge, the way a grass block's side does. Nothing sticks out past the cube: the overhang is drawn.
 *
 *  <p>Each is its host rock with the moss block's map colour: {@code ofFullCopy(host)} gives the strength, the tool rule and the sound.
 *  Loot (a data file): silk touch gives the block itself, otherwise exactly the host's non-silk drop. They are in {@code #moss_topped},
 *  which is mineable by pickaxe and blocks motion; they are not in {@code #dirt} and not in {@code base_stone_overworld}, do not spread and
 *  are not bonemealable (a plain {@link Block} does neither). The blocks are built when this class loads; {@link #register()} puts them in
 *  the registries once, from WorldgenContent.register, so the in-memory tests register them the way the game does. */
public final class MossToppedContent {
    private MossToppedContent() {}
    public static final String PREFIX = "moss_topped_";
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath("realistic_worldgen",path);}

    private static final Map<String,Block> BY_NAME = new LinkedHashMap<>();
    private static final Map<String,Block> HOST_OF = new LinkedHashMap<>();
    private static final Map<Block,Block> OF = new IdentityHashMap<>();
    static {
        add("stone",Blocks.STONE);
        add("deepslate",Blocks.DEEPSLATE);
        add("granite",Blocks.GRANITE);
        add("diorite",Blocks.DIORITE);
        add("andesite",Blocks.ANDESITE);
        add("tuff",Blocks.TUFF);
        add("calcite",Blocks.CALCITE);
        add("blackstone",Blocks.BLACKSTONE);
        add("sandstone",Blocks.SANDSTONE);
        add("red_sandstone",Blocks.RED_SANDSTONE);
        add("smooth_basalt",Blocks.SMOOTH_BASALT);
        add("dolerite",RockContent.rock(RockFamily.DOLERITE));
        add("limestone",RockContent.rock(RockFamily.LIMESTONE));
        add("serpentinite",OphioliteContent.SERPENTINITE);
        add("peridotite",OphioliteContent.PERIDOTITE);
    }

    private static void add(String name,Block host) {
        var block=new Block(BlockBehaviour.Properties.ofFullCopy(host)
                .setId(ResourceKey.create(Registries.BLOCK,id(PREFIX+name)))
                .mapColor(Blocks.MOSS_BLOCK.defaultBlockState().getMapColor(EmptyBlockGetter.INSTANCE,BlockPos.ZERO)));
        BY_NAME.put(name,block);HOST_OF.put(name,host);OF.put(host,block);
    }

    /** The moss-topped block of a host rock, or null for any other block. */
    public static Block of(Block host) {return OF.get(host);}
    /** The block named {@code moss_topped_<name>} (the name without the prefix), or null. */
    public static Block block(String name) {return BY_NAME.get(name);}
    /** The host rock a moss-topped block is made of. */
    public static Block hostOf(String name) {return HOST_OF.get(name);}
    /** Every moss-topped block by name (without the prefix), in the order of the design's list. */
    public static Map<String,Block> all() {return Collections.unmodifiableMap(BY_NAME);}
    /** The items, in the same order. */
    public static List<Item> items() {
        var out=new ArrayList<Item>();
        for(var b:BY_NAME.values()) out.add(b.asItem());
        return out;
    }

    /** Called from WorldgenContent.register. */
    public static void register() {
        for(var e:BY_NAME.entrySet()) {
            var key=id(PREFIX+e.getKey());
            Registry.register(BuiltInRegistries.BLOCK,key,e.getValue());
            var item=new BlockItem(e.getValue(),new Item.Properties().setId(ResourceKey.create(Registries.ITEM,key)).useBlockDescriptionPrefix());
            Registry.register(BuiltInRegistries.ITEM,key,item);item.registerBlocks(Item.BY_BLOCK,item);
        }
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->
                entries.insertAfter(Items.MOSS_BLOCK,items().toArray(new Item[0])));
    }
}
