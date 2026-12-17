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
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/** VO-16a. Volcanic ash lying on the ground, one to eight layers of two sixteenths each, shaped and replaced the way
 *  vanilla snow is (a layer on a layer adds one; a single layer yields to any block placed into it) but inert: it does not
 *  melt, tick or fall. VO-25's ash-fall scheduler decides where it lies and how thick, and writes it through
 *  {@code EruptionWrites}; this class only is the block. */
public final class AshLayerBlock extends Block {
    public static final int MAX_LAYERS=8;
    public static final IntegerProperty LAYERS=IntegerProperty.create("layers",1,MAX_LAYERS);
    /** Indexed by layer count (0 unused): the outline, two sixteenths per layer. */
    private static final VoxelShape[] SHAPES=Block.boxes(MAX_LAYERS,layers->Block.column(16,0,2*layers));

    public AshLayerBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(LAYERS,1));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(LAYERS);}

    public static boolean isAshLayer(BlockState state) {return state.getBlock() instanceof AshLayerBlock;}

    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return SHAPES[state.getValue(LAYERS)];
    }
    /** As snow: a single layer is walked through, thicker ash stops one layer below its surface so it can be stepped onto. */
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        int layers=state.getValue(LAYERS);
        return layers==1?Shapes.empty():SHAPES[layers-1];
    }
    @Override protected VoxelShape getBlockSupportShape(BlockState state,BlockGetter level,BlockPos pos) {return SHAPES[state.getValue(LAYERS)];}
    /** Vanilla snow overrides this too: the default is the collision shape, which at eight layers is one layer short of the
     *  cube, so ash drew and lit as a block that does not fill its cell. */
    @Override protected VoxelShape getVisualShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return SHAPES[state.getValue(LAYERS)];
    }
    /** As snow: a whole cube of ash shades its neighbours like any full block (0.2); thinner ash does not. The default reads
     *  the collision shape, which is never full for ash, so eight layers lit its neighbours as if it were open air. */
    @Override protected float getShadeBrightness(BlockState state,BlockGetter level,BlockPos pos) {
        return state.getValue(LAYERS)==MAX_LAYERS?0.2F:1.0F;
    }
    /** Eight layers close the cell's top face (the support shape is the whole cube), so snow lies in the cell above as a
     *  normal layer; the collision shape is a layer short, which vanilla's snow {@code canSurvive} does not accept. */
    public static boolean carriesSnowAbove(BlockState state) {return isAshLayer(state)&&state.getValue(LAYERS)==MAX_LAYERS;}
    @Override protected boolean useShapeForLightOcclusion(BlockState state) {return true;}
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {
        return type==PathComputationType.LAND&&state.getValue(LAYERS)<5;
    }

    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        var below=pos.below();
        var support=level.getBlockState(below);
        return support.is(this)&&support.getValue(LAYERS)==MAX_LAYERS||support.isFaceSturdy(level,below,Direction.UP);
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        return !state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbour,random);
    }

    @Override protected boolean canBeReplaced(BlockState state,BlockPlaceContext context) {
        int layers=state.getValue(LAYERS);
        if(context.getItemInHand().is(asItem())&&layers<MAX_LAYERS)
            return !context.replacingClickedOnBlock()||context.getClickedFace()==Direction.UP;
        return layers==1;
    }
    @Override public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        var existing=context.getLevel().getBlockState(context.getClickedPos());
        if(existing.is(this)) return existing.setValue(LAYERS,Math.min(MAX_LAYERS,existing.getValue(LAYERS)+1));
        return super.getStateForPlacement(context);
    }
}
