package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** R388. Tillandsia, the plant a lomas is: a grey-green rosette of stiff scaly leaves that has NO ROOTS at all and is
 *  not attached to anything. It lies loose on bare sand, pavement and rock and takes every drop of water it will ever
 *  get out of the fog, through its own leaves.
 *
 *  So it is the one plant in this mod that grows on ANY solid top -- sand, gravel, halite crust, stone pavement, bare
 *  rock -- and refuses nothing except what it could not lie on. That is the opposite of every other plant here, and it
 *  is the whole point: a player who finds green on a hillside where there is no soil at all has found the thing R388
 *  is about. Vanilla has no rootless plant and nothing grey-green that grows on stone, so this is a block rather than a
 *  tinted reuse (R225).
 *
 *  Low and wide, because a tillandsia is a flat rosette lying down rather than a tuft standing up. */
public final class TillandsiaBlock extends VegetationBlock {
    private static final VoxelShape SHAPE=Block.column(13.0,0.0,6.0);
    public TillandsiaBlock(Properties properties) {super(properties);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    /** Anything it can lie on. A rootless plant asks nothing of the ground but that it be there. */
    @Override protected boolean mayPlaceOn(BlockState state,BlockGetter level,BlockPos pos) {
        return state.isFaceSturdy(level,pos,net.minecraft.core.Direction.UP);
    }
}
