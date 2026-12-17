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

/** Quicksilver beads: a scatter of liquid-silver droplets on a cave floor near a pool, a flat decal a quarter of a texel above the
 *  ground. A harmless film (only the liquid itself poisons): no item, no loot, no collision, breaks at a touch, replaceable like
 *  snow cover, and it survives only on a sturdy top face. */
public final class QuicksilverBeadsBlock extends Block {
    private static final VoxelShape SHAPE=Block.box(0,0,0,16,1,16);

    public QuicksilverBeadsBlock(Properties properties) {super(properties);}

    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos) {
        BlockPos below=pos.below();return level.getBlockState(below).isFaceSturdy(level,below,Direction.UP);
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighborPos,BlockState neighbor,RandomSource random) {
        return direction==Direction.DOWN&&!state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighborPos,neighbor,random);
    }
}
