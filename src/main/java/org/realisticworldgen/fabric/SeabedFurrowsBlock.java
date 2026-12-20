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
import net.minecraft.world.phys.shapes.VoxelShape;

/** R363, R225. The ploughed sea floor a walrus leaves behind it.
 *
 *  R225 says add a block only where nothing vanilla is honest to the place, and nothing is: this is not gravel, not
 *  dirt, not suspicious sand, and not a farmland-style tilled block -- it is a shallow trench scraped through soft
 *  sediment by an animal's face, with the sorted coarse stuff heaped along its edges, and it reads as a LINE rather
 *  than as a patch. That last part is why it is a thin block laid ON the floor rather than a replacement for the
 *  floor: a furrow through sand is still sand, and a block that swallowed the sea bed's own material would make a
 *  walrus's lane change colour where it crossed from sand onto silt.
 *
 *  Three depths, because a herd works the same bed more than once and R302 asks that the work a player finds show
 *  how much of it there was. Waterlogged, always, in practice: it is the sea floor.
 *
 *  It collides with nothing, breaks instantly, and drops nothing at all. That is deliberate. The furrow is EVIDENCE
 *  and not a resource -- what is worth gathering is the shells lying in it ({@link SeaShellsBlock}) -- and a player
 *  who swims a lane of them should be reading the sea bed, not mining it. */
public final class SeabedFurrowsBlock extends Block implements SimpleWaterloggedBlock {
    /** How many times this patch has been worked over. */
    public static final int MAX=3;
    public static final IntegerProperty FURROWS=IntegerProperty.create("furrows",1,MAX);
    public static final BooleanProperty WATERLOGGED=BlockStateProperties.WATERLOGGED;
    /** A scrape deep, and barely deeper for being worked twice: a walrus ploughs a trench, not a pit. */
    private static final VoxelShape[] SHAPES={Block.column(16,0,1),Block.column(16,0,2),Block.column(16,0,2)};

    public SeabedFurrowsBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FURROWS,1).setValue(WATERLOGGED,true));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(FURROWS,WATERLOGGED);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return SHAPES[state.getValue(FURROWS)-1];
    }
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return net.minecraft.world.phys.shapes.Shapes.empty();
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        var below=pos.below();
        return level.getBlockState(below).isFaceSturdy(level,below,Direction.UP);
    }
    /** A second pass over the same patch deepens the trench rather than laying a second block. */
    @Override protected boolean canBeReplaced(BlockState state,BlockPlaceContext context) {
        return context.getItemInHand().is(asItem())&&state.getValue(FURROWS)<MAX||super.canBeReplaced(state,context);
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var existing=context.getLevel().getBlockState(context.getClickedPos());
        if(existing.is(this)) return existing.setValue(FURROWS,Math.min(MAX,existing.getValue(FURROWS)+1));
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
