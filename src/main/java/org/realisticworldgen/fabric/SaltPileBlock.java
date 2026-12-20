package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.jspecify.annotations.Nullable;

/** Snow's stacking and shapes, with mineral support and no melting.
 *
 *  R230. Waterloggable, keeping its layers: salt precipitates out of a concentrated brine and settles on the bed under
 *  the water, so a pile has to be able to lie in it. {@link #WATERLOGGED} defaults to false, which is what every salt
 *  pile saved before the property existed loads as; the blockstate file names layers only, so each of its eight
 *  models serves both the dry and the drowned state; the loot table reads layers only, so a drowned pile drops what a
 *  dry one does. It still never random-ticks: salt under water does not melt, and a dissolving pile would empty the
 *  lake bed a player came to find. Placed in water it takes the water in, a bucket can fill or empty it, and a
 *  waterlogged pile keeps the water scheduled to flow as any other waterlogged block does. */
public final class SaltPileBlock extends SnowLayerBlock implements SimpleWaterloggedBlock {
    public static final BooleanProperty WATERLOGGED=BlockStateProperties.WATERLOGGED;

    public SaltPileBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(LAYERS,1).setValue(WATERLOGGED,false));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(LAYERS,WATERLOGGED);}
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {}
    /** No item: an empty hand reads as this block's item, and vanilla's snow test would recurse through a
     *  DirectionalPlaceContext (a falling block landing) forever. An empty hand only replaces the thinnest layer. */
    @Override protected boolean canBeReplaced(BlockState state,BlockPlaceContext context) {
        return context.getItemInHand().isEmpty()?state.getValue(LAYERS)==1:super.canBeReplaced(state,context);
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        var below=pos.below();var support=level.getBlockState(below);
        return support.is(this)&&support.getValue(LAYERS)==8
                ||support.isFaceSturdy(level,below,Direction.UP);
    }
    /** A layer added to a pile keeps the pile's water; a new pile takes in the water source it is placed into. */
    @Override public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        var state=super.getStateForPlacement(context);
        if(state==null||context.getLevel().getBlockState(context.getClickedPos()).is(this)) return state;
        return state.setValue(WATERLOGGED,context.getLevel().getFluidState(context.getClickedPos()).isSourceOfType(Fluids.WATER));
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbourState,RandomSource random) {
        if(state.getValue(WATERLOGGED)) ticks.scheduleTick(pos,Fluids.WATER,Fluids.WATER.getTickDelay(level));
        // A pile that loses its support is destroyed as snow is; the level's destroyBlock leaves the water it held.
        return super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbourState,random);
    }
    @Override protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED)?Fluids.WATER.getSource():super.getFluidState(state);
    }
}
