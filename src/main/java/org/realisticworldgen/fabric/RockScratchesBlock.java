package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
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

/** BD-5 (BEAR-DENS 4.3). ROCK SCRATCHES: the gouges a bear leaves in the rock of its den, on a wall, a floor lip or, where it
 *  reached up, the ceiling. A cutout plate of pale rakes on any of the six faces of a cell, laid against the stone or dirt
 *  behind it; the host shows through every texel the gouges do not cover.
 *
 *  {@code facing} is the way the plate looks, out of the wall into the cell (as {@link ClawMarksBlock}'s does), and the block
 *  behind it is {@code pos.relative(facing.opposite)}; that block must be a {@code base_stone_overworld} or {@code dirt}
 *  block with a sturdy face toward the cell. {@code marks} (1 to 3) is how deeply it is scored. Instant to break, no
 *  collision, drops nothing: it is a scar, not an item. */
public final class RockScratchesBlock extends Block {
    public static final EnumProperty<Direction> FACING=BlockStateProperties.FACING;
    public static final int MOST=3;
    public static final IntegerProperty MARKS=IntegerProperty.create("marks",1,MOST);

    /** One texel proud of the host on each of the six faces, indexed by the direction the plate looks. */
    private static final VoxelShape[] SHAPES=new VoxelShape[6];
    static {
        SHAPES[Direction.UP.ordinal()]=Block.box(0,0,0,16,1,16);
        SHAPES[Direction.DOWN.ordinal()]=Block.box(0,15,0,16,16,16);
        SHAPES[Direction.NORTH.ordinal()]=Block.box(0,0,15,16,16,16);
        SHAPES[Direction.SOUTH.ordinal()]=Block.box(0,0,0,16,16,1);
        SHAPES[Direction.WEST.ordinal()]=Block.box(15,0,0,16,16,16);
        SHAPES[Direction.EAST.ordinal()]=Block.box(0,0,0,1,16,16);
    }

    public RockScratchesBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING,Direction.SOUTH).setValue(MARKS,1));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(FACING,MARKS);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return SHAPES[state.getValue(FACING).ordinal()];
    }
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return Shapes.empty();
    }
    /** Whether a block is a host the rakes can be cut into: the overworld's stones, and soil. */
    public static boolean isHost(BlockState host) {return isHost(host::is);}
    /** The same rule over a tag predicate, so a test needs no bound tags (the {@code DenGoal.rockFace} pattern). */
    public static boolean isHost(java.util.function.Predicate<net.minecraft.tags.TagKey<Block>> in) {
        return in.test(BlockTags.BASE_STONE_OVERWORLD)||in.test(BlockTags.DIRT);
    }
    /** The scratches hang on the host behind them and fall if it is taken away or is not a host at all. */
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        var facing=state.getValue(FACING);
        var behind=pos.relative(facing.getOpposite());
        var host=level.getBlockState(behind);
        return isHost(host)&&host.isFaceSturdy(level,behind,facing);
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,
                                               Direction direction,BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        return state.canSurvive(level,pos)?state:Blocks.AIR.defaultBlockState();
    }
    /** More of the same used on a scored face scores it deeper. */
    @Override protected boolean canBeReplaced(BlockState state,BlockPlaceContext context) {
        return !context.isSecondaryUseActive()&&context.getItemInHand().is(asItem())&&state.getValue(MARKS)<MOST
                &&context.getClickedFace()==state.getValue(FACING)||super.canBeReplaced(state,context);
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var existing=context.getLevel().getBlockState(context.getClickedPos());
        if(existing.is(this)) return existing.setValue(MARKS,Math.min(MOST,existing.getValue(MARKS)+1));
        var fresh=defaultBlockState().setValue(FACING,context.getClickedFace());
        return fresh.canSurvive(context.getLevel(),context.getClickedPos())?fresh:null;
    }
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return true;}
}
