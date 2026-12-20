package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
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
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Locale;

/** pkg/speleo. A HANGING ROOT, in three states, so a root that is six blocks long is six different blocks and not one tile six times.
 *
 *  Vanilla's {@code hanging_roots} is one block with one tile: a long root repeats the same pattern block after block, and nothing in it is a root's end. This is a
 *  family with the shape of vanilla's cave vines or pointed dripstone: {@link Part#BASE} where it leaves the soil or the roof (a thick, knobbly collar of bark),
 *  {@link Part#MIDDLE} (thin strands, drawn in three phases chosen by position so a long one does not repeat) and {@link Part#TIP} (fine rootlets thinning to hair, with a bead
 *  of water). The state is COMPUTED FROM THE NEIGHBOURS, as a cave vine's head and plant are: a solid block above makes it a base; a root above and a root below, a
 *  middle; a root above and nothing below, a tip. It is a flat cut-out cross of two planes, as vanilla's hanging roots are.
 *
 *  It survives only while a solid block or another root is above it; when that goes it is removed. It has no collision, is replaceable, breaks at a touch, gives itself,
 *  is waterloggable as vanilla's is, and is offset in the column as vanilla's is, so a fringe is never a row. */
public final class HangingRootBlock extends Block implements SimpleWaterloggedBlock {
    /** Which part of a root this block is. */
    public enum Part implements StringRepresentable {
        BASE,MIDDLE,TIP;
        @Override public String getSerializedName() {return name().toLowerCase(Locale.ROOT);}
    }
    public static final EnumProperty<Part> PART=EnumProperty.create("part",Part.class);
    public static final BooleanProperty WATERLOGGED=BlockStateProperties.WATERLOGGED;
    private static final VoxelShape SHAPE_BASE=Block.box(2,4,2,14,16,14),SHAPE_MIDDLE=Block.box(4,0,4,12,16,12),SHAPE_TIP=Block.box(5,2,5,11,16,11);

    public HangingRootBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(PART,Part.BASE).setValue(WATERLOGGED,Boolean.FALSE));
    }

    /** The part of a root from what is round it: a solid block above is a base; otherwise a root below is a middle and nothing below is a tip. */
    public static Part partOf(boolean solidAbove,boolean rootBelow) {
        return solidAbove?Part.BASE:rootBelow?Part.MIDDLE:Part.TIP;
    }
    /** A root holds while a solid block or another root is above it. */
    public static boolean survives(boolean solidAbove,boolean rootAbove) {return solidAbove||rootAbove;}

    private boolean solidAbove(LevelReader level,BlockPos pos) {
        var above=pos.above();
        return level.getBlockState(above).isFaceSturdy(level,above,Direction.DOWN);
    }
    private Part part(LevelReader level,BlockPos pos) {
        return partOf(solidAbove(level,pos),level.getBlockState(pos.below()).is(this));
    }
    /** The state a root of {@code length} blocks has at {@code index} from its top, as {@link #partOf} would settle it (what a generator lays). */
    public BlockState segment(int index,int length) {
        return defaultBlockState().setValue(PART,index==0?Part.BASE:index>=length-1?Part.TIP:Part.MIDDLE);
    }

    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return (switch(state.getValue(PART)) {case BASE->SHAPE_BASE;case MIDDLE->SHAPE_MIDDLE;case TIP->SHAPE_TIP;}).move(state.getOffset(pos));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(PART,WATERLOGGED);}
    @Override protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED)?Fluids.WATER.getSource():super.getFluidState(state);
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        return survives(solidAbove(level,pos),level.getBlockState(pos.above()).is(this));
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var level=context.getLevel();var pos=context.getClickedPos();
        var state=defaultBlockState().setValue(PART,part(level,pos))
                .setValue(WATERLOGGED,level.getFluidState(pos).isSourceOfType(Fluids.WATER));
        return state.canSurvive(level,pos)?state:null;
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighborPos,BlockState neighbor,RandomSource random) {
        if(state.getValue(WATERLOGGED)) ticks.scheduleTick(pos,Fluids.WATER,Fluids.WATER.getTickDelay(level));
        if(direction==Direction.UP&&!state.canSurvive(level,pos)) return Blocks.AIR.defaultBlockState();
        if(direction==Direction.UP||direction==Direction.DOWN) return state.setValue(PART,part(level,pos));
        return super.updateShape(state,level,ticks,pos,direction,neighborPos,neighbor,random);
    }
}
