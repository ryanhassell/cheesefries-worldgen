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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** R268. A wall fern: the maidenhair and spleenwort that root in the wet cracks of a tiankeng's limestone and arch
 *  straight out of a vertical face. Nothing vanilla is one — every vanilla fern roots in the ground, vines are a curtain
 *  rather than a plant, hanging roots and the pale garden's moss hang from a ceiling, and glow lichen is a mat (R225) —
 *  so it is its own block: it takes the horizontal face it is attached to as its state, survives as long as that face
 *  does, and pops off the moment the rock behind it goes.
 *
 *  Only a side face, never the top or the underside of a block: a fern that can stand on the ground is a vanilla fern,
 *  and one hanging off a ceiling is the hanging moss this mod already has. */
public final class WallFernBlock extends Block {
    /** The face of the neighbouring block the fern is rooted in: the rock is in this direction from the fern. */
    public static final EnumProperty<Direction> FACING=EnumProperty.create("facing",Direction.class,
            Direction.NORTH,Direction.SOUTH,Direction.EAST,Direction.WEST);
    private static final VoxelShape SHAPE=Block.column(14,1,15);
    public WallFernBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING,Direction.NORTH));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {builder.add(FACING);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    @Override protected boolean isPathfindable(BlockState state,PathComputationType type) {return false;}
    @Override protected boolean propagatesSkylightDown(BlockState state) {return true;}
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        Direction to=state.getValue(FACING);
        BlockPos at=pos.relative(to);
        return level.getBlockState(at).isFaceSturdy(level,at,to.getOpposite());
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var level=context.getLevel();var pos=context.getClickedPos();
        for(Direction face:context.getNearestLookingDirections()) {
            Direction attach=face.getOpposite();
            if(attach.getAxis().isVertical()) continue;
            var state=defaultBlockState().setValue(FACING,attach);
            if(state.canSurvive(level,pos)) return state;
        }
        return null;
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        return direction==state.getValue(FACING)&&!state.canSurvive(level,pos)?net.minecraft.world.level.block.Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbour,random);
    }
}
