package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LiquidBlockContainer;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** R215. Red seaweed: the understory of a kelp forest's rock, the branched, flattened crimson blades of red algae (Chondracanthus,
 *  Gigartina, the Rhodophyta that turf a reef between the kelp's holdfasts). Nothing vanilla is honest for it: seagrass is a
 *  flowering plant of sand and mud, kelp is a brown alga that climbs, and coral is an animal of warm water. So it is its own
 *  plant, rooted on rock under water exactly as seagrass is (the same survival and placement rule, copied from SeagrassBlock,
 *  without its bone meal, since red algae do not grow into tall seagrass): only in a full block of water, on a sturdy face,
 *  breaking at once, and giving itself up only to shears. */
public final class RedSeaweedBlock extends VegetationBlock implements LiquidBlockContainer {
    private static final VoxelShape SHAPE=Block.column(12.0,0.0,12.0);
    public RedSeaweedBlock(Properties properties) {super(properties);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return SHAPE;}
    @Override protected boolean mayPlaceOn(BlockState state,BlockGetter level,BlockPos pos) {
        return state.isFaceSturdy(level,pos,Direction.UP)&&!state.is(BlockTags.CANNOT_SUPPORT_SEAGRASS);
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        FluidState fluid=context.getLevel().getFluidState(context.getClickedPos());
        return fluid.is(FluidTags.WATER)&&fluid.isFull()?super.getStateForPlacement(context):null;
    }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbour,RandomSource random) {
        BlockState updated=super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbour,random);
        if(!updated.isAir()) ticks.scheduleTick(pos,Fluids.WATER,Fluids.WATER.getTickDelay(level));
        return updated;
    }
    @Override protected FluidState getFluidState(BlockState state) {return Fluids.WATER.getSource(false);}
    @Override public boolean canPlaceLiquid(LivingEntity owner,BlockGetter level,BlockPos pos,BlockState state,Fluid fluid) {return false;}
    @Override public boolean placeLiquid(LevelAccessor level,BlockPos pos,BlockState state,FluidState fluid) {return false;}
}
