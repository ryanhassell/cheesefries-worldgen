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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** R484. A stromatolite: rock that is alive on top. A mat of cyanobacteria a few millimetres thick traps the carbonate
 *  mud the water carries and precipitates more of its own, and grows up through each new layer toward the light, so over
 *  a few thousand years it builds a mound or a column of fine convex-up laminae with the living mat as its skin. They
 *  were the only life on Earth for two billion years; now they survive only where the water is too salty for anything to
 *  graze the mat -- Hamelin Pool in Shark Bay above all, a lagoon cut off behind a bank where the sea evaporates to twice
 *  its salt.
 *
 *  Nothing vanilla is honest for it: coral is an animal's skeleton and grows in open reef water; calcite and dripstone are
 *  grown by no life at all. So it is its own block: the laminated rock of the column, and the column's {@link #TOP}, a
 *  low dome drawn with the dark living mat over it, which is what a field of them in the shallows is seen by. It is
 *  WATERLOGGED where it stands in the sea (its dome leaves room for water), and a column built on turns its old top into
 *  rock, the mat always on the uppermost block. */
public final class StromatoliteBlock extends Block implements SimpleWaterloggedBlock {
    public static final BooleanProperty TOP=BooleanProperty.create("top");
    public static final BooleanProperty WATERLOGGED=BlockStateProperties.WATERLOGGED;
    /** The dome: a broad foot, stepping in to a rounded cap three quarters of a block up. */
    private static final VoxelShape DOME=Shapes.or(Block.column(16.0,0.0,6.0),Block.column(14.0,6.0,10.0),Block.column(10.0,10.0,13.0));

    public StromatoliteBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(TOP,Boolean.TRUE).setValue(WATERLOGGED,Boolean.FALSE));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(TOP,WATERLOGGED);}
    /** A column's rock ({@code top} false) or its domed living top, standing in water or not. */
    public BlockState state(boolean top,boolean waterlogged) {return defaultBlockState().setValue(TOP,top).setValue(WATERLOGGED,waterlogged);}

    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return state.getValue(TOP)?DOME:Shapes.block();
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        return state(true,context.getLevel().getFluidState(context.getClickedPos()).isSourceOfType(Fluids.WATER));
    }
    /** A stromatolite set on a stromatolite's dome makes the dome rock under it: the mat lives only on the top. */
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        if(state.getValue(WATERLOGGED)) ticks.scheduleTick(pos,Fluids.WATER,Fluids.WATER.getTickDelay(level));
        if(direction==Direction.UP&&state.getValue(TOP)&&neighbour.is(this)) return state.setValue(TOP,false).setValue(WATERLOGGED,false);
        return state;
    }
    /** Only the dome leaves room for water; the column's rock is a whole block. */
    @Override public boolean canPlaceLiquid(net.minecraft.world.entity.LivingEntity by,BlockGetter level,BlockPos pos,BlockState state,
                                            net.minecraft.world.level.material.FluidState fluid) {
        return state.getValue(TOP)&&SimpleWaterloggedBlock.super.canPlaceLiquid(by,level,pos,state,fluid);
    }
    @Override protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED)?Fluids.WATER.getSource():super.getFluidState(state);
    }
}
