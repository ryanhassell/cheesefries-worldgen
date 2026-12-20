package org.realisticworldgen.fabric.wood;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.realisticworldgen.fabric.bird.BirdSeason;

/** R307, R401. A SAP WELL: a row of small holes a woodpecker has drilled through the bark of a LIVING tree, and the sap
 *  that runs out of them.
 *
 *  A woodpecker works two kinds of wood and they are different work. Dead wood it chisels for grubs and cuts its hole
 *  in. LIVE wood, in spring and summer, it rings with neat rows of shallow wells and comes back to lick what bleeds
 *  from them -- and so does everything else that feeds on sugar: R401's sugar gliders above all, which is why the glider
 *  was written against this block before it existed ({@link org.realisticworldgen.fabric.mob.CanopyLife}).
 *
 *  A plate on the face of the trunk, in the air in front of the bark as a bear's claw marks are, with {@link #SAP} for
 *  how much is running: 0 is a dry well and 3 a well running down the bark. It fills again on its own, on a random
 *  tick, while the tree behind it is alive and it is not winter; an animal that drinks takes one ({@link #drink}). A
 *  well on a dead tree runs dry and stays dry, which is the honest end of it. */
public final class SapWellBlock extends Block {
    public static final EnumProperty<Direction> FACING=BlockStateProperties.HORIZONTAL_FACING;
    public static final int MOST=3;
    public static final IntegerProperty SAP=IntegerProperty.create("sap",0,MOST);
    private static final VoxelShape[] SHAPES=new VoxelShape[4];
    static {
        // A plate a texel proud of the bark, on the side the bark is: FACING is the way the well faces OUT, so the
        // trunk is behind it.
        SHAPES[Direction.NORTH.get2DDataValue()]=Block.box(3,2,15,13,14,16);
        SHAPES[Direction.SOUTH.get2DDataValue()]=Block.box(3,2,0,13,14,1);
        SHAPES[Direction.WEST.get2DDataValue()]=Block.box(15,2,3,16,14,13);
        SHAPES[Direction.EAST.get2DDataValue()]=Block.box(0,2,3,1,14,13);
    }

    public SapWellBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING,Direction.NORTH).setValue(SAP,MOST));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(FACING,SAP);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return SHAPES[state.getValue(FACING).get2DDataValue()];
    }
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return Shapes.empty();
    }
    /** The trunk it is drilled into. */
    public static BlockPos trunk(BlockPos well,BlockState state) {return well.relative(state.getValue(FACING).getOpposite());}
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        return Hollows.trunk(level.getBlockState(trunk(pos,state)));
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,
                                               Direction direction,BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        return state.canSurvive(level,pos)?state:Blocks.AIR.defaultBlockState();
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var face=context.getClickedFace();
        if(face.getAxis().isVertical()) return null;
        var state=defaultBlockState().setValue(FACING,face);
        return state.canSurvive(context.getLevel(),context.getClickedPos())?state:null;
    }
    @Override protected BlockState rotate(BlockState state,Rotation rotation) {return state.setValue(FACING,rotation.rotate(state.getValue(FACING)));}
    @Override protected BlockState mirror(BlockState state,Mirror mirror) {return state.rotate(mirror.getRotation(state.getValue(FACING)));}

    @Override protected boolean isRandomlyTicking(BlockState state) {return state.getValue(SAP)<MOST;}
    /** THE SAP RISES: a step on a random tick, from a live tree, outside winter. */
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        if(!living(level,pos,state)) return;
        if(BirdSeason.season(level,pos)==BirdSeason.Season.WINTER) return;
        if(random.nextInt(3)==0) level.setBlock(pos,state.setValue(SAP,state.getValue(SAP)+1),3);
    }
    /** Whether the tree behind the well is alive: bark on it, and a crown on the trunk. */
    public static boolean living(LevelReader level,BlockPos pos,BlockState state) {
        var behind=level.getBlockState(trunk(pos,state));
        return Wood.of(behind)!=null&&!Wood.bare(behind)&&!Hollows.dying(level,trunk(pos,state));
    }
    /** Whether it has sap in it now: the glider's contract is never to be sent to a dry one. */
    public static boolean running(BlockState state) {return state.getBlock() instanceof SapWellBlock&&state.getValue(SAP)>0;}
    /** Report a drink only after the well has actually given up one measure of sap. */
    public static boolean drink(Level level,BlockPos pos) {
        if(level.isClientSide()||!level.isLoaded(pos)) return false;
        var state=level.getBlockState(pos);
        if(!running(state)) return false;
        return level.setBlock(pos,state.setValue(SAP,state.getValue(SAP)-1),3);
    }

    @Override protected void onPlace(BlockState state,Level level,BlockPos pos,BlockState old,boolean moved) {
        WoodIndex.placed(level,pos,WoodIndex.Kind.WELL);
    }
    @Override protected void affectNeighborsAfterRemoval(BlockState state,ServerLevel level,BlockPos pos,boolean moved) {
        if(!(level.getBlockState(pos).getBlock() instanceof SapWellBlock)) WoodIndex.removed(level,pos,WoodIndex.Kind.WELL);
    }
}
