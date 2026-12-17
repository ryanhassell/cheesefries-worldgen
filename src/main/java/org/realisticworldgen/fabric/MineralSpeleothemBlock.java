package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.level.block.SpeleothemBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import org.realisticworldgen.planet.Speleothems;

/** pkg/speleo. A speleothem of one MINERAL ({@link Speleothems.Family}): the stalactite that hangs from a roof and the stalagmite that stands where it drips, in
 *  the five thicknesses 26.3's own speleothem knows, one class registered once per mineral rather than a class a mineral. Built on vanilla's {@link SpeleothemBlock}
 *  (the abstract block pointed dripstone and the sulfur spike share), so it has their states exactly -- {@code vertical_direction}, {@code thickness},
 *  {@code waterlogged} -- and their rules AND THEIR SHAPES: the outline and the collision of every thickness are vanilla's own, with the same random offset in the
 *  column, so it is hit, walked round and broken exactly as pointed dripstone is. A segment needs the rock it hangs from or the segment above it (below it, pointing
 *  up), and what hangs from a segment that goes comes down with it. It is in {@code minecraft:speleothems}, which is how a segment knows its own kind.
 *
 *  It is drawn as vanilla draws pointed dripstone and as the mod draws its icicle and its pointed halite: a flat cut-out cross of two textured planes, the
 *  silhouette and the taper drawn in the texture (see {@code art/_tools/speleo_assets.py}); a formation that points up is the same model turned over.
 *
 *  What it is NOT is a dripstone: a different mineral, so a different tile, a different hardness and sound; it does not grow (nothing here knows how long the water
 *  has dripped) and it gives itself to any tool. */
public final class MineralSpeleothemBlock extends SpeleothemBlock {
    public final Speleothems.Family family;

    public MineralSpeleothemBlock(Properties properties,Speleothems.Family family) {
        super(Blocks.STONE.defaultBlockState(),properties);
        this.family=family;
    }

    /** The segment {@code index} blocks from a formation's root in one {@code length} long, as 26.3's speleothem names its own when it is placed. */
    public static SpeleothemThickness thickness(int index,int length) {
        return index>=length-1?SpeleothemThickness.TIP:index==length-2?SpeleothemThickness.FRUSTUM:index==0?SpeleothemThickness.BASE:SpeleothemThickness.MIDDLE;
    }
    /** One segment pointing down (a stalactite) or up (a stalagmite). */
    public BlockState segment(Direction pointing,SpeleothemThickness thickness) {
        return defaultBlockState().setValue(TIP_DIRECTION,pointing).setValue(THICKNESS,thickness).setValue(WATERLOGGED,Boolean.FALSE);
    }

    @Override protected int getStalactiteLandingSound() {return LevelEvent.SOUND_POINTED_DRIPSTONE_LAND;}
    /** It never lengthens. */
    @Override protected boolean canGrow(LevelReader level,BlockPos pos) {return false;}
    @Override public void growStalactiteOrStalagmiteIfPossible(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {}
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {}
    /** A falling formation breaks where it lands: the sound and the shards of it. */
    @Override public void onBrokenAfterFall(Level level,BlockPos pos,FallingBlockEntity entity) {
        if(!entity.isSilent()) level.levelEvent(LevelEvent.PARTICLES_DESTROY_BLOCK,pos,Block.getId(entity.getBlockState()));
    }
}
