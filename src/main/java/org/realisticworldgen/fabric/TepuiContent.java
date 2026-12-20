package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HangingMossBlock;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

/** R381: what a tepui has that vanilla does not (R225).
 *
 *  THE ROCK. A tepui is quartzite -- metamorphosed quartz sand, nearly white with a pink and buff cast, hard enough to
 *  hold a two-hundred-block vertical face while the mudstone under it is worn out from beneath. Nothing vanilla is that
 *  rock: sandstone is a desert's yellow and is soft, plain stone is a grey granite, calcite is a carbonate this mod
 *  already spends on karst, and a quartz block is a crafted thing that has never looked like worldgen. And the CRUST over
 *  it is the other half of what a tepui looks like: a film of cyanobacteria and lichen a fraction of a millimetre thick,
 *  which is the whole reason a tepui reads black from the forest at its foot and pale only where a slab has lately come
 *  away. One block each, because a player who breaks the black surface should find the white rock under it.
 *
 *  THE PLANTS. Both grow nowhere below, which is the requirement: the stiff rosette in mats on the open crust and the sun
 *  pitcher in the wet seams and round the pools. Neither has anything vanilla to stand in for it -- vanilla has no
 *  carnivorous plant at all, and every vanilla ground plant needs soil, which a summit does not have.
 *
 *  THE WALL'S MOSS AND THE CLOUD. Beards of green moss hang under the ledges of the wall, and a slow drift of mist moves
 *  through the air of all three bands. The moss is vanilla's own {@link HangingMossBlock} behaviour with a wet mountain's
 *  green in place of the pale garden's grey: the only thing wrong with the pale one here is its colour, so the rule is
 *  reused and the art is new. R268's tiankeng hangs the same moss under its overhangs, and the páramo breathes the same
 *  mist.
 *
 *  Everything else the three bands use is vanilla or already this mod's: moss, moss carpet, ferns, large ferns, bushes,
 *  glow lichen, podzol, coarse dirt, peat (R232), and R268's {@code wall_fern} for the fern rooted in a crack of the wall,
 *  which is exactly the plant that requirement added and there is no reason to draw it twice. */
public final class TepuiContent {
    private TepuiContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** The cap rock, fresh: pale, sugary, hard. */
    public static final Block QUARTZITE=new Block(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("quartzite"))).mapColor(MapColor.TERRACOTTA_WHITE)
            .instrument(NoteBlockInstrument.BASEDRUM).sound(BlockSoundSets.STONE).strength(2.0F,7).requiresCorrectToolForDrops());
    /** The same rock under its black film of algae and lichen: what a tepui actually shows. */
    public static final Block CRUSTED_QUARTZITE=new Block(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("crusted_quartzite"))).mapColor(MapColor.COLOR_BLACK)
            .instrument(NoteBlockInstrument.BASEDRUM).sound(BlockSoundSets.STONE).strength(2.0F,7).requiresCorrectToolForDrops());
    /** The summit's own rosette. */
    public static final TepuiRosetteBlock TEPUI_ROSETTE=new TepuiRosetteBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("tepui_rosette"))).mapColor(MapColor.PLANT).replaceable()
            .noCollision().instabreak().sound(BlockSoundSets.GRASS).ignitedByLava().pushReaction(PushReaction.POPPED));
    /** The summit's carnivore. */
    public static final SunPitcherBlock SUN_PITCHER=new SunPitcherBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("sun_pitcher"))).mapColor(MapColor.PLANT).replaceable()
            .noCollision().instabreak().sound(BlockSoundSets.GRASS).ignitedByLava().pushReaction(PushReaction.POPPED));

    /** Moss hanging in beards under a ledge: vanilla's hanging moss rule, a wet mountain's colour. */
    public static final HangingMossBlock HANGING_MOSS=new HangingMossBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("hanging_moss"))).mapColor(MapColor.PLANT).replaceable()
            .noCollision().instabreak().sound(BlockSoundSets.MOSS_CARPET).ignitedByLava().pushReaction(PushReaction.POPPED));

    /** The three bands' biomes, for what has to know one from its biome rather than from the model. */
    public static final ResourceKey<Biome> TEPUI_SUMMIT_BIOME=ResourceKey.create(Registries.BIOME,id("tepui_summit"));
    public static final ResourceKey<Biome> TEPUI_WALL_BIOME=ResourceKey.create(Registries.BIOME,id("tepui_wall"));
    public static final ResourceKey<Biome> TEPUI_TALUS_BIOME=ResourceKey.create(Registries.BIOME,id("tepui_talus"));

    static void register() {
        var moss=block("hanging_moss",HANGING_MOSS);
        var quartzite=block("quartzite",QUARTZITE);
        var crusted=block("crusted_quartzite",CRUSTED_QUARTZITE);
        var rosette=block("tepui_rosette",TEPUI_ROSETTE);
        var pitcher=block("sun_pitcher",SUN_PITCHER);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            entries.accept(quartzite);entries.accept(crusted);entries.accept(rosette);entries.accept(pitcher);entries.accept(moss);
        });
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.BUILDING_BLOCKS).register(entries->{
            entries.accept(quartzite);entries.accept(crusted);
        });
    }
    private static BlockItem block(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }
}
