package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** R215. A purple sea urchin (Strongylocentrotus purpuratus) on a kelp forest's rock: the grazer whose fronts eat a forest down
 *  to bare rock and leave an urchin barren behind them. Nothing vanilla is one: a sea pickle is a colonial tunicate that glows,
 *  and coral is a reef animal of warm water. So it is its own small block, a spined dome six texels across, standing on any
 *  top face a sea pickle can (the survival rule copied from SeaPickleBlock) and waterlogged where it is placed in water, as a
 *  sea pickle is. It makes no light, breaks at once and drops itself. */
public final class SeaUrchinBlock extends VegetationBlock implements SimpleWaterloggedBlock {
    public static final BooleanProperty WATERLOGGED=BlockStateProperties.WATERLOGGED;
    private static final VoxelShape SHAPE=Block.column(8.0,0.0,5.0);
    public SeaUrchinBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(WATERLOGGED,true));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(WATERLOGGED);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    @Override protected boolean mayPlaceOn(BlockState state,BlockGetter level,BlockPos pos) {
        return !state.getCollisionShape(level,pos).getFaceShape(Direction.UP).isEmpty()||state.isFaceSturdy(level,pos,Direction.UP);
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        BlockPos below=pos.below();
        return mayPlaceOn(level.getBlockState(below),level,below);
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        FluidState fluid=context.getLevel().getFluidState(context.getClickedPos());
        BlockState state=super.getStateForPlacement(context);
        return state==null?null:state.setValue(WATERLOGGED,fluid.isSourceOfType(Fluids.WATER));
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        if(!state.canSurvive(level,pos)) return net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        if(state.getValue(WATERLOGGED)) ticks.scheduleTick(pos,Fluids.WATER,Fluids.WATER.getTickDelay(level));
        return super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbour,random);
    }
    @Override protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED)?Fluids.WATER.getSource():super.getFluidState(state);
    }
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return false;}
}
