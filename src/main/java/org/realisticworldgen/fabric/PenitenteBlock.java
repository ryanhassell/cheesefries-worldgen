package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.LightLayer;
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

import java.util.HashMap;
import java.util.Map;

/** R481. Penitentes: the knife-blade spikes a high snowfield is carved into where the air is too dry for snow to melt.
 *  Under a strong sun in air that thin and dry, snow does not melt, it SUBLIMES, and sublimation cools the surface it
 *  leaves; so any hollow that starts takes the sun deeper than the ridges beside it, and the field runs away into ranks
 *  of blades, taller than a man, leaning toward the noon sun, the troughs between them running east and west under the
 *  sun's daily path. Darwin crossed a field of them in the Andes in 1835; the name is the hooded penitents of a Spanish
 *  procession, which is what a field of them looks like.
 *
 *  Nothing vanilla is honest for them: snow lies in layers and blocks, packed and blue ice are glacier ice, and none of
 *  them stands. So this is a blade in segments, built on pointed dripstone's idiom -- one block a segment, each drawn to
 *  meet the one under it -- but a blade rather than a cone: wide across the sun's path and thin along it, tapering to an
 *  edge, and LEANING, each segment set further toward the sun than the one under it.
 *
 *  A segment is named by where it stands in its blade: {@link #BELOW} segments under it and {@link #ABOVE} over it. The
 *  lean is a function of the height over the blade's foot, so it reads off BELOW; the taper is a function of the
 *  distance down from the tip, so it reads off ABOVE; and together they make every joint meet, whatever the blade's
 *  height (two to four at generation). {@link #FACING} is the way it leans, toward the noon sun.
 *
 *  It stands on snow or ice and on the segment under it: a blade whose foot is broken comes down, segment by segment,
 *  as a stalagmite does, while breaking one higher up leaves the stump standing. It is hard névé -- a shovel takes it
 *  for two snowballs, silk touch for itself -- and it melts by a lamp as snow does. */
public final class PenitenteBlock extends Block {
    public static final EnumProperty<Direction> FACING=BlockStateProperties.HORIZONTAL_FACING;
    public static final IntegerProperty BELOW=IntegerProperty.create("below",0,3),ABOVE=IntegerProperty.create("above",0,3);
    /** A blade's height in blocks: the tallest a segment's two counts can name. */
    public static final int TALLEST=4;

    public PenitenteBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING,Direction.NORTH).setValue(BELOW,0).setValue(ABOVE,0));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(FACING,BELOW,ABOVE);}

    /** Segment {@code index} (from the foot) of a blade {@code height} tall, leaning toward {@code sun}. */
    public BlockState segment(Direction sun,int index,int height) {
        return defaultBlockState().setValue(FACING,sun).setValue(BELOW,index).setValue(ABOVE,height-1-index);
    }

    // ---- Thin collision for the native-pixel fin written by art/_tools/lay_penitentes.py. ----
    /** One broad but one-eighth-block-thick fin. Its transparent sprite supplies the ragged outline and subsidiary peaks. */
    public static int[] box(int below,int above) {
        int height=below+above+1;
        double middle=16*below+8,d=16*height-1-middle;
        int width=Math.clamp(2+(int)Math.ceil(10*d/Math.max(1,16*height-1)),2,12);
        if(below<height*.68) width=14;// the two secondary pinnacles rise through most of the lower sail
        return new int[]{8-width/2,0,7,8+width/2,16,9};
    }
    private static final Map<Integer,Map<Direction,VoxelShape>> SHAPES=new HashMap<>();
    static {
        for(int below=0;below<TALLEST;below++) for(int above=0;above<TALLEST;above++) {
            int[] b=box(below,above);VoxelShape shape=Block.box(b[0],b[1],b[2],b[3],b[4],b[5]);
            SHAPES.put(below*TALLEST+above,Shapes.rotateHorizontal(shape));
        }
    }
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return SHAPES.get(state.getValue(BELOW)*TALLEST+state.getValue(ABOVE)).get(state.getValue(FACING));
    }

    /** The ground a blade stands in: snow and ice, with a face to stand on. */
    static boolean ground(BlockState state,LevelReader level,BlockPos pos) {
        return (state.is(BlockTags.SNOW)||state.is(BlockTags.ICE)||state.is(WorldgenContent.DIRTY_ICE))&&state.isFaceSturdy(level,pos,Direction.UP);
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        var below=level.getBlockState(pos.below());
        int index=state.getValue(BELOW);
        if(index==0) return ground(below,level,pos.below());
        return below.is(this)&&below.getValue(BELOW)==index-1&&below.getValue(FACING)==state.getValue(FACING);
    }
    /** A segment whose support has gone goes, and the next over it in turn: the level destroys it, dropping its snow. */
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        return direction==Direction.DOWN&&!state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbour,random);
    }
    /** Set down alone, a blade's first segment leaning the way the player faces; set on the tip of a blade shorter than
     *  {@link #TALLEST}, its next segment, and the blade under it re-tapered to the new tip ({@link #setPlacedBy}). */
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var level=context.getLevel();var pos=context.getClickedPos();
        var under=level.getBlockState(pos.below());
        if(under.is(this)&&under.getValue(ABOVE)==0&&under.getValue(BELOW)<TALLEST-1)
            return under.setValue(BELOW,under.getValue(BELOW)+1);
        var state=defaultBlockState().setValue(FACING,context.getHorizontalDirection());
        return state.canSurvive(level,pos)?state:null;
    }
    @Override public void setPlacedBy(Level level,BlockPos pos,BlockState state,LivingEntity by,ItemStack stack) {
        var at=pos.below();
        for(int above=1;above<TALLEST;above++,at=at.below()) {
            var under=level.getBlockState(at);
            if(!under.is(this)) break;
            level.setBlock(at,under.setValue(ABOVE,above),Block.UPDATE_CLIENTS);
        }
    }
    /** Melts under a bright lamp, as snow does. */
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        if(level.getBrightness(LightLayer.BLOCK,pos)>11) level.destroyBlock(pos,false);
    }
    @Override protected BlockState rotate(BlockState state,Rotation rotation) {return state.setValue(FACING,rotation.rotate(state.getValue(FACING)));}
    @Override protected BlockState mirror(BlockState state,Mirror mirror) {return state.rotate(mirror.getRotation(state.getValue(FACING)));}
}
