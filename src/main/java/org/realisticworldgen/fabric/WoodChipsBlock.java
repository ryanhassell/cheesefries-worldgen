package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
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

/** R301, R302, R225, R378. THE CHIPS: pale fresh wood on the ground under a trunk a beaver is cutting.
 *
 *  R302 says what leavings are for -- "its work is ALSO left at block scale ... a player who never watches the animal
 *  still finds what it did" -- and chips are the cheapest and the clearest of all of them. A litter of white chips at
 *  the foot of a waisted trunk is a sentence: something has been cutting this tree, and it was not a player.
 *
 *  They DEEPEN with the work ({@link #CHIPS}), they lie in water as well as on land, because half of a beaver's
 *  cutting is at the water's edge, and they are worth picking up: they burn. */
public final class WoodChipsBlock extends Block implements SimpleWaterloggedBlock {
    public static final int MOST=3;
    public static final IntegerProperty CHIPS=IntegerProperty.create("chips",1,MOST);
    public static final BooleanProperty WATERLOGGED=BlockStateProperties.WATERLOGGED;
    private static final VoxelShape[] SHAPES={Block.box(0,0,0,16,1,16),Block.box(0,0,0,16,2,16),Block.box(0,0,0,16,3,16)};

    public WoodChipsBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(CHIPS,1).setValue(WATERLOGGED,false));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(CHIPS,WATERLOGGED);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return SHAPES[state.getValue(CHIPS)-1];
    }
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return Shapes.empty();
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        return level.getBlockState(pos.below()).isFaceSturdy(level,pos.below(),Direction.UP);
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,
                                               Direction direction,BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        if(state.getValue(WATERLOGGED)) ticks.scheduleTick(pos,Fluids.WATER,Fluids.WATER.getTickDelay(level));
        return state.canSurvive(level,pos)?state:Blocks.AIR.defaultBlockState();
    }
    @Override protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED)?Fluids.WATER.getSource(false):super.getFluidState(state);
    }
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return true;}

    /** Another pass of the teeth: one more layer of chips, to a heap. */
    public static BlockState more(BlockState existing,boolean wet) {
        int chips=existing.getBlock() instanceof WoodChipsBlock?existing.getValue(CHIPS):0;
        return WorldgenContent.WOOD_CHIPS.defaultBlockState().setValue(CHIPS,Math.min(MOST,chips+1)).setValue(WATERLOGGED,wet);
    }
    /** R307. ONE MORE LAYER OF CHIPS AT A PLACE, from anything that cuts wood. A beaver's teeth and a woodpecker's bill
     *  leave the same litter -- pale fresh wood at the foot of the tree -- and the meeting of the two animals is this one
     *  block, written once (R302). Lays nothing where chips cannot lie. Returns whether anything was laid. */
    public static boolean lay(net.minecraft.server.level.ServerLevel level,BlockPos at) {
        var here=level.getBlockState(at);
        boolean water=here.is(Blocks.WATER);
        if(!here.isAir()&&!(here.getBlock() instanceof WoodChipsBlock)&&!water) return false;
        if(!level.getBlockState(at.below()).isFaceSturdy(level,at.below(),Direction.UP)) return false;
        if(here.getBlock() instanceof WoodChipsBlock&&here.getValue(CHIPS)>=MOST) return false;
        boolean wet=level.getFluidState(at).is(net.minecraft.tags.FluidTags.WATER);
        level.setBlock(at,more(here,wet),Block.UPDATE_ALL);
        return true;
    }
}
