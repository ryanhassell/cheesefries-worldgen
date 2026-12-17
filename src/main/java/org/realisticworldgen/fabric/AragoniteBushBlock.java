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
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class AragoniteBushBlock extends Block {
    private static final VoxelShape BUSH_SHAPE=Block.column(12.0,0.0,12.0);
    private static final VoxelShape TUFT_SHAPE=Block.column(12.0,4.0,16.0);
    private final boolean hanging;
    public AragoniteBushBlock(Properties properties,boolean hanging) {super(properties);this.hanging=hanging;}
    /** True for the roof tuft, false for the floor bush. */
    public boolean hangs() {return hanging;}
    /** The side of the block that holds the plant: below for a bush, above for a tuft. */
    private Direction supportSide() {return hanging?Direction.UP:Direction.DOWN;}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return hanging?TUFT_SHAPE:BUSH_SHAPE;}
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        BlockPos support=pos.relative(supportSide());
        return level.getBlockState(support).isFaceSturdy(level,support,supportSide().getOpposite());
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,BlockPos neighborPos,BlockState neighbor,RandomSource random) {
        return direction==supportSide()&&!state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighborPos,neighbor,random);
    }
}
