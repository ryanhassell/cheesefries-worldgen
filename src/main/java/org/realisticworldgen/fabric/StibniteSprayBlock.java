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
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A stibnite spray: a fan of lead-grey needles of antimony sulphide that grew from one point on the floor or roof of a hot, ore-bearing
 *  cave, the distal (cooler) end of a mercury cave's veins. Its own block, not a vanilla one: nothing vanilla is a metal-sulphide
 *  crystal. Like the lavacicle it has no growth and no ticking: it points away from the face it grew on (UP stands on a floor, DOWN
 *  hangs from a roof), breaks when that face is taken away, and is drawn as a cross of needles. It drops itself. */
public final class StibniteSprayBlock extends Block {
    /** Which way the tip points: DOWN hangs from a roof, UP stands on a floor. */
    public static final EnumProperty<Direction> TIP=BlockStateProperties.VERTICAL_DIRECTION;
    private static final VoxelShape HANGING=Block.box(3,4,3,13,16,13),STANDING=Block.box(3,0,3,13,12,13);
    public StibniteSprayBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(TIP,Direction.DOWN));
    }
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {
        return state.getValue(TIP)==Direction.DOWN?HANGING:STANDING;
    }
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        Direction tip=state.getValue(TIP);BlockPos support=pos.relative(tip.getOpposite());
        return level.getBlockState(support).isFaceSturdy(level,support,tip);
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighborPos,BlockState neighbor,RandomSource random) {
        return direction==state.getValue(TIP).getOpposite()&&!state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighborPos,neighbor,random);
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        // Placed against a ceiling it hangs; against anything else it stands, as long as there is floor to stand on.
        var state=defaultBlockState().setValue(TIP,context.getClickedFace()==Direction.DOWN?Direction.DOWN:Direction.UP);
        if(state.canSurvive(context.getLevel(),context.getClickedPos())) return state;
        var other=state.setValue(TIP,state.getValue(TIP)==Direction.DOWN?Direction.UP:Direction.DOWN);
        return other.canSurvive(context.getLevel(),context.getClickedPos())?other:null;
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(TIP);}
}
