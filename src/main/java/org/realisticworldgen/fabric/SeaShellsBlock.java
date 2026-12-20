package org.realisticworldgen.fabric;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** R296, R225. The shells a sea otter lets go: the empty halves gather on the floor under a raft and, over time, up the
 *  slope into the shallows. Nothing vanilla is a bed of broken shell -- a sea pickle is an animal, gravel is stone, and
 *  neither reads as the pale litter of a shell beach -- so this is a block of its own, a scatter one to four shells
 *  deep, waterlogged where it is laid in water, that a player walks over and picks up.
 *
 *  Like vanilla leaf litter it is laid in quarters (shell 1 the north-west quarter, 2 the west half, 3 that and the
 *  south-east quarter, 4 the whole floor) and it has a horizontal {@link #FACING}, so the one tile turns four ways and no
 *  two neighbouring beds show the same pattern. Each shell is a one-pixel-tall raised element (models/block/sea_shells_N,
 *  written by art/shells-quartzsand/shells3d.py from the texture), not a flat quad. The player's facing sets it on
 *  placement; where the game or the worldgen lays shells it is random ({@link #laid}, {@link #facingOf}).
 *
 *  Laying a shell on a bed of them deepens it rather than replacing it, exactly as a sea pickle or a candle stacks, and the
 *  bed drops as many shells as it holds. It is instantly broken, it stops nothing walking over it, and it carries no
 *  collision of its own: it is litter, not a step. */
public final class SeaShellsBlock extends Block implements SimpleWaterloggedBlock {
    /** One to four shells, counted the way a sea pickle counts its pickles but under its own name: a blockstate file that
     *  said {@code pickles} on a bed of shells would be a lie a reader has to decode. */
    public static final int MAX=4;
    public static final IntegerProperty SHELLS=IntegerProperty.create("shells",1,MAX);
    public static final BooleanProperty WATERLOGGED=BlockStateProperties.WATERLOGGED;
    public static final EnumProperty<Direction> FACING=BlockStateProperties.HORIZONTAL_FACING;
    /** One pixel deep whatever the count, the way vanilla leaf litter is: the shells are a pixel tall and a bed of four is
     *  still under an ankle. */
    private static final VoxelShape SHAPE=Block.column(16,0,1);

    public SeaShellsBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(SHELLS,1).setValue(WATERLOGGED,false).setValue(FACING,Direction.NORTH));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(SHELLS,WATERLOGGED,FACING);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return SHAPE;
    }
    @Override protected BlockState rotate(BlockState state,Rotation rotation) {return state.setValue(FACING,rotation.rotate(state.getValue(FACING)));}
    @Override protected BlockState mirror(BlockState state,Mirror mirror) {return state.rotate(mirror.getRotation(state.getValue(FACING)));}

    /** The horizontal facing a unit roll (0 up to 1, from a seeded worldgen roll or a mob's nextDouble) picks, evenly over the four. */
    public static Direction facingOf(double unit) {
        return Direction.from2DDataValue(Math.min(3,Math.max(0,(int)(unit*4))));
    }
    /** What the player's horizontal look direction makes the bed face, as vanilla litter does: back toward the player. */
    public static Direction facingFor(Direction looking) {return looking.getOpposite();}
    /** A bed of {@code shells} (clamped to one to {@link #MAX}) as the game or the worldgen lays it, facing at random. */
    public static BlockState laid(int shells,boolean waterlogged,RandomSource random) {
        return laid(shells,waterlogged,facingOf(random.nextDouble()));
    }
    /** The same with the facing already chosen (the seeded worldgen rolls its own). */
    public static BlockState laid(int shells,boolean waterlogged,Direction facing) {
        return SeaOtterContent.SEA_SHELLS.defaultBlockState()
                .setValue(SHELLS,Math.max(1,Math.min(MAX,shells))).setValue(WATERLOGGED,waterlogged).setValue(FACING,facing);
    }
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return net.minecraft.world.phys.shapes.Shapes.empty();
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        var below=pos.below();
        return level.getBlockState(below).isFaceSturdy(level,below,Direction.UP);
    }
    /** A shell laid on shells deepens the bed. */
    @Override protected boolean canBeReplaced(BlockState state,BlockPlaceContext context) {
        return context.getItemInHand().is(asItem())&&state.getValue(SHELLS)<MAX||super.canBeReplaced(state,context);
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var existing=context.getLevel().getBlockState(context.getClickedPos());
        if(existing.is(this)) return existing.setValue(SHELLS,Math.min(MAX,existing.getValue(SHELLS)+1));
        var fluid=context.getLevel().getFluidState(context.getClickedPos());
        return defaultBlockState().setValue(WATERLOGGED,fluid.isSourceOfType(Fluids.WATER)).setValue(FACING,facingFor(context.getHorizontalDirection()));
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
