package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** R386. A cluster of dates: the heavy strands of fruit a date palm hangs from the top of its trunk, among the frond
 *  bases, amber going to brown as they ripen. It hangs, so it holds only UNDER the palm itself -- its trunk or a frond --
 *  and falls away the moment that is gone, as fruit does: a cluster floating where a crown was cut away would be the
 *  unsupported block R168 forbids. No collision, broken by hand. */
public final class DateClusterBlock extends Block {
    private static final VoxelShape SHAPE=Block.box(3,2,3,13,16,13);
    public DateClusterBlock(Properties properties) {super(properties);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        return OasisContent.palm(level.getBlockState(pos.above()));
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,
                                               BlockPos pos,Direction direction,BlockPos neighborPos,
                                               BlockState neighbor,RandomSource random) {
        if(direction==Direction.UP&&!canSurvive(state,level,pos)) return Blocks.AIR.defaultBlockState();
        return state;
    }
}
