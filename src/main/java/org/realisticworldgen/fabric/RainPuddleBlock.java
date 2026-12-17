package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.util.RandomSource;

/** Weather-owned, non-fluid 1/16-block wet cover. It cannot spread, flow, fill buckets, or enter water budgets. */
public final class RainPuddleBlock extends Block {
    public static final Identifier ID=Identifier.fromNamespaceAndPath(RealisticWorldgen.ID,"rain_puddle");
    public static final ResourceKey<Block> KEY=ResourceKey.create(Registries.BLOCK,ID);
    private static final VoxelShape SHAPE=Block.column(16,0,1);
    public RainPuddleBlock(Properties properties){super(properties);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context){return SHAPE;}
    @Override protected boolean canSurvive(BlockState state,LevelReader level,BlockPos pos){return level.getBlockState(pos.below()).isFaceSturdy(level,pos.below(),Direction.UP);}
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,
                                                Direction direction,BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        return direction==Direction.DOWN&&!state.canSurvive(level,pos)?Blocks.AIR.defaultBlockState()
                :super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbour,random);
    }
}
