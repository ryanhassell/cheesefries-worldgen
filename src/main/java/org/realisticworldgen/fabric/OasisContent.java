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
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;

/** R386: the oasis's biome, and what the oasis grows that vanilla does not -- the date palm.
 *
 *  THE DATE PALM is a proper tree with its own wood, not an oak recoloured. A palm is a monocot: it has no bark and no
 *  rings, and what clothes its trunk is the BASES of its old fronds, left when each frond died and was shed, laid up the
 *  stem in a close spiral of overlapping diamonds -- which is what {@link #DATE_PALM_LOG}'s side is drawn from, and why
 *  its cut end is a pale fibrous pith scattered with the dark dots of its vascular bundles instead of a ring pattern.
 *  Its FRONDS ({@link #DATE_PALM_FRONDS}) are long, arching and pinnate, the leaflets set in a V along a stiff midrib,
 *  and grey-green -- a date palm's leaf carries a wax against the desert sun that makes a stand of them glaucous rather
 *  than the bright green of a coconut. And the DATES themselves hang under the crown in heavy amber clusters
 *  ({@link #DATES}), which is what a date palm is grown for and the thing a player would name it by.
 *
 *  Nothing else in the oasis is new: its water is water, its reeds are R391's bulrush, its salt is R249's halite and
 *  this mod's salt pile, and the grass, ferns and bushes under the palms are vanilla's (R225). */
public final class OasisContent {
    private OasisContent() {}
    private static Identifier id(String path) {return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,path);}

    /** R386. The date palm's trunk: the spiral of old frond bases, grey-brown, on a stem of pale fibre. */
    public static final RotatedPillarBlock DATE_PALM_LOG=new RotatedPillarBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("date_palm_log"))).mapColor(MapColor.TERRACOTTA_BROWN)
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASS)
            .strength(2F).sound(SoundType.WOOD).ignitedByLava());
    /** R386. Its fronds: glaucous, pinnate, open enough to see the sky through. */
    public static final LeavesBlock DATE_PALM_FRONDS=new LeavesBlock(
            net.minecraft.world.level.block.sounds.AmbientLeavesBlockSoundPlayer.noAmbientSound(),BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("date_palm_fronds"))).mapColor(MapColor.PLANT)
            .strength(.2F).randomTicks().sound(SoundType.GRASS).noOcclusion()
            .isValidSpawn((state,level,pos,type)->false).isSuffocating((state,level,pos)->false)
            .isViewBlocking((state,level,pos,box)->false).ignitedByLava().pushReaction(PushReaction.POPPED));
    /** R386. A cluster of dates hanging under the crown. See {@link DateClusterBlock}. */
    public static final DateClusterBlock DATES=new DateClusterBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK,id("dates"))).mapColor(MapColor.COLOR_ORANGE)
            .noCollision().instabreak().sound(SoundType.CAVE_VINES).noOcclusion().ignitedByLava().pushReaction(PushReaction.POPPED));

    /** R386. The oasis's biome: the water, its salt rim and its green. */
    public static final ResourceKey<Biome> OASIS_BIOME=ResourceKey.create(Registries.BIOME,id("oasis"));

    static void register() {
        var log=block("date_palm_log",DATE_PALM_LOG);
        var fronds=block("date_palm_fronds",DATE_PALM_FRONDS);
        var dates=block("dates",DATES);
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.NATURAL_BLOCKS).register(entries->{
            entries.accept(log);entries.accept(fronds);entries.accept(dates);
        });
    }
    /** Whether a block is a date palm's own: what a cluster of dates may hang from. */
    public static boolean palm(net.minecraft.world.level.block.state.BlockState state) {
        return state.is(DATE_PALM_LOG)||state.is(DATE_PALM_FRONDS)||state.is(net.minecraft.world.level.block.Blocks.JUNGLE_LEAVES);
    }
    private static BlockItem block(String name,Block block) {
        Registry.register(BuiltInRegistries.BLOCK,id(name),block);
        var item=new BlockItem(block,new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id(name))).useBlockDescriptionPrefix());
        Registry.register(BuiltInRegistries.ITEM,id(name),item);item.registerBlocks(Item.BY_BLOCK,item);
        return item;
    }
}
