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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** BD-5 (BEAR-DENS 4.3). A FLAT SCATTER on a den floor: loose bone sticks, fish spines, snagged fur, a berry stain, an antler
 *  shed. One to four (or three, or two) of them lie on one cell, each placed on top of the last the way vanilla's pink petals
 *  are, and every one of them is a decal a bear's path walks straight over: no collision, instant to break, and it goes if
 *  the floor under it does.
 *
 *  The amount is a state ({@code amount}), so a generator can scatter a thin or a heavy cell without a second block, and the
 *  horizontal {@code facing} turns the decal so a floor of them is never a repeated stamp. The upper bound differs by block
 *  (4 bones, 4 fish bones, 4 fur tufts, 3 berry stains, 2 antler sheds), so the property is a static of the flavour that
 *  has it: the state definition is built inside the superclass constructor, before any instance field exists. */
public class DenScatterBlock extends Block {
    public static final EnumProperty<Direction> FACING=BlockStateProperties.HORIZONTAL_FACING;
    public static final IntegerProperty AMOUNT_4=IntegerProperty.create("amount",1,4);
    public static final IntegerProperty AMOUNT_3=IntegerProperty.create("amount",1,3);
    public static final IntegerProperty AMOUNT_2=IntegerProperty.create("amount",1,2);

    /** A decal is one to two texels deep: one for a pair, two for a heap. */
    private static final VoxelShape THIN=Block.box(0,0,0,16,1,16),HEAP=Block.box(0,0,0,16,2,16);

    /** The up-to-four flavour (bones, fish bones, fur tufts). */
    public DenScatterBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING,Direction.NORTH).setValue(amountProperty(),1));
    }

    /** The up-to-three flavour (berry stains). */
    public static final class Three extends DenScatterBlock {
        public Three(Properties properties) {super(properties);}
        @Override public IntegerProperty amountProperty() {return AMOUNT_3;}
    }
    /** The up-to-two flavour (antler sheds). */
    public static final class Two extends DenScatterBlock {
        public Two(Properties properties) {super(properties);}
        @Override public IntegerProperty amountProperty() {return AMOUNT_2;}
    }

    /** The amount property of this block; overridden by the narrower flavours. It returns a static, so it is safe to call
     *  while the state definition is being built. */
    public IntegerProperty amountProperty() {return AMOUNT_4;}
    public int max() {return amountProperty().getPossibleValues().size();}

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(FACING,amountProperty());
    }
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return state.getValue(amountProperty())>2?HEAP:THIN;
    }
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return Shapes.empty();
    }
    /** It lies on a floor that can hold it up. */
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        var below=pos.below();
        return level.getBlockState(below).isFaceSturdy(level,below,Direction.UP);
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,
                                               Direction direction,BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        return state.canSurvive(level,pos)?state:Blocks.AIR.defaultBlockState();
    }
    /** Another of the same item, used on a cell that has some, adds to it, up to the most. */
    @Override protected boolean canBeReplaced(BlockState state,BlockPlaceContext context) {
        return !context.isSecondaryUseActive()&&context.getItemInHand().is(asItem())&&state.getValue(amountProperty())<max()
                ||super.canBeReplaced(state,context);
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var existing=context.getLevel().getBlockState(context.getClickedPos());
        if(existing.is(this)) return existing.setValue(amountProperty(),Math.min(max(),existing.getValue(amountProperty())+1));
        return defaultBlockState().setValue(FACING,context.getHorizontalDirection().getOpposite());
    }
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return true;}
}
