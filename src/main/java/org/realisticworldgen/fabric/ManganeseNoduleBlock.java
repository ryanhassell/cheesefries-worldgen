package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** One loose specimen. Ordinary mining and block loot handle collection, including a placed specimen. */
public final class ManganeseNoduleBlock extends Block implements SimpleWaterloggedBlock {
    static final BooleanProperty WATERLOGGED=BlockStateProperties.WATERLOGGED;
    // Fit the taller north stones and lower south cluster without catching water above the pile.
    static final VoxelShape SHAPE=Shapes.or(Block.box(4,0,4,9,4,7),Block.box(4,0,7,12,3,12));

    ManganeseNoduleBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(WATERLOGGED,false));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(WATERLOGGED);
    }
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return SHAPE;
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        var below=pos.below();
        return level.getBlockState(below).isFaceSturdy(level,below,Direction.UP);
    }
    static boolean openWater(BlockState state) {
        return state.is(Blocks.WATER)&&state.getFluidState().isSource();
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var current=context.getLevel().getBlockState(context.getClickedPos());
        if(current.getFluidState().isEmpty()) return defaultBlockState();
        return openWater(current)?defaultBlockState().setValue(WATERLOGGED,true):null;
    }
    @Override protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED)?Fluids.WATER.getSource():super.getFluidState(state);
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,
                                                Direction side,BlockPos neighbor,BlockState other,RandomSource random) {
        // AIR requests vanilla destroyBlock, which drops once and restores this state's fluid.
        if(side==Direction.DOWN&&!state.canSurvive(level,pos)) return Blocks.AIR.defaultBlockState();
        if(state.getValue(WATERLOGGED)) ticks.scheduleTick(pos,Fluids.WATER,Fluids.WATER.getTickDelay(level));
        return state;
    }
}
