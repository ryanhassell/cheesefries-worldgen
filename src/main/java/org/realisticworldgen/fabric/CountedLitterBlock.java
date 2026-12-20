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
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** DECO-BLOCKS DB-2. The shared body of the two small-stone count blocks ({@link LoosePebblesBlock}, {@link CavePearlsBlock}):
 *  the {@link SeaShellsBlock} pattern, one to four of a thing lying on a sturdy floor, waterlogged where it is laid in water,
 *  no collision, stacking by placement. The count property is a subclass's own static (a blockstate file that said
 *  {@code shells} on a bed of pebbles would be a lie), so the subclass names it through {@link #count()}: that method is
 *  called while {@code Block}'s constructor builds the state definition, before any field of the subclass exists, and so must
 *  return a static. */
abstract class CountedLitterBlock extends Block implements SimpleWaterloggedBlock {
    static final int MAX=4;
    static final BooleanProperty WATERLOGGED=BlockStateProperties.WATERLOGGED;
    private final VoxelShape[] shapes;

    CountedLitterBlock(Properties properties,VoxelShape[] shapes) {
        super(properties);
        this.shapes=shapes;
        registerDefaultState(stateDefinition.any().setValue(count(),1).setValue(WATERLOGGED,false));
    }
    /** The block's count property (1..4). Must return a static field. */
    abstract IntegerProperty count();

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(count(),WATERLOGGED);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return shapes[state.getValue(count())-1];
    }
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return Shapes.empty();}
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        var below=pos.below();
        return level.getBlockState(below).isFaceSturdy(level,below,Direction.UP);
    }
    /** One laid on a cell of them deepens the cell, up to four. */
    @Override protected boolean canBeReplaced(BlockState state,BlockPlaceContext context) {
        return context.getItemInHand().is(asItem())&&state.getValue(count())<MAX||super.canBeReplaced(state,context);
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var existing=context.getLevel().getBlockState(context.getClickedPos());
        if(existing.is(this)) return existing.setValue(count(),Math.min(MAX,existing.getValue(count())+1));
        var fluid=context.getLevel().getFluidState(context.getClickedPos());
        return defaultBlockState().setValue(WATERLOGGED,fluid.isSourceOfType(Fluids.WATER));
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        if(!state.canSurvive(level,pos)) return Blocks.AIR.defaultBlockState();
        if(state.getValue(WATERLOGGED)) ticks.scheduleTick(pos,Fluids.WATER,Fluids.WATER.getTickDelay(level));
        return super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbour,random);
    }
    @Override protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED)?Fluids.WATER.getSource():super.getFluidState(state);
    }
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return true;}
}
