package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** R254. The living rosette of a frailejón: one whorl of thick leaves under dense white felt, on top of a
 *  {@link FrailejonTrunkBlock} trunk or flat on the peat where the plant is still young. The felt is the whole point of
 *  the plant — it is what lets it stand through a frost every night of the year and a burning noon every day of it —
 *  and nothing vanilla is a felted rosette (R225).
 *
 *  It spreads past its own block, as a rosette does, breaks at once, and goes with the trunk it stood on, so a frailejón
 *  is never left as a headless stump or a crown in the air. */
public final class FrailejonBlock extends Block {
    private static final VoxelShape SHAPE=Block.column(14,0,12);
    public FrailejonBlock(Properties properties) {super(properties);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return false;}
    @Override protected boolean propagatesSkylightDown(BlockState state) {return true;}
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        return FrailejonTrunkBlock.roots(level.getBlockState(pos.below()));
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        return direction==Direction.DOWN&&!state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbour,random);
    }
}
