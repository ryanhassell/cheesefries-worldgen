package org.realisticworldgen.fabric;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** R232. Cotton grass ({@code Eriophorum}), the sedge every bog carries and the one plant on a bog that is visible from
 *  a distance: a wiry stem with a head of white seed hair that blows about all summer.
 *
 *  A plant and nothing more -- no collision, instant to break, pushed apart by a piston -- and it grows only on what a
 *  bog is made of, so it cannot be replanted on a lawn or a field. Vanilla's own short grass is the wrong plant and the
 *  wrong colour for this ground and carries no seed head, which is the whole of what a player recognises here (R225). */
public final class CottonGrassBlock extends VegetationBlock {
    /** Taller and narrower than vanilla's short grass, because a tuft of cotton grass stands up out of the moss. */
    private static final VoxelShape SHAPE=Block.column(12.0,0.0,14.0);
    public CottonGrassBlock(Properties properties) {super(properties);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    @Override protected boolean mayPlaceOn(BlockState state,BlockGetter level,BlockPos pos) {
        return state.is(WorldgenContent.SPHAGNUM_MOSS)||state.is(WorldgenContent.RED_SPHAGNUM)||state.is(WorldgenContent.PEAT);
    }
}
