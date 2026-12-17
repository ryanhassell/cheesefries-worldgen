package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BucketPickup;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Optional;

/**
 * Dormant registered provenance marker for generated surface-flood water.
 *
 * <p>Its model renders a water-like volume, but it deliberately exposes no vanilla fluid. A vanilla source fluid can
 * participate in neighbouring flow ticks and create unmarked water outside this owner's recession set. It has a distinct
 * block identity, no item, and no live placement owner.</p>
 */
final class SurfaceFloodWaterBlock extends Block implements BucketPickup {
    SurfaceFloodWaterBlock(Properties properties){super(properties);}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context){return Shapes.empty();}
    @Override protected boolean skipRendering(BlockState state,BlockState neighbor,Direction direction){return neighbor.is(this)||super.skipRendering(state,neighbor,direction);}
    @Override protected float getShadeBrightness(BlockState state,BlockGetter level,BlockPos pos){return 1;}
    @Override public ItemStack pickupBlock(LivingEntity user,LevelAccessor level,BlockPos pos,BlockState state) {
        boolean permitted=!(level instanceof net.minecraft.server.level.ServerLevel server)
                ||SurfaceFloodPlayerRemovalService.permit(server,pos);
        if(!removeAfterPermit(level,pos,permitted))return ItemStack.EMPTY;
        return new ItemStack(Items.WATER_BUCKET);
    }
    static boolean removeAfterPermit(LevelAccessor level,BlockPos pos,boolean permitted) {
        return permitted&&level.setBlock(pos,Blocks.AIR.defaultBlockState(),Block.UPDATE_ALL_IMMEDIATE);
    }
    @Override public Optional<SoundEvent> getPickupSound(){return Fluids.WATER.getPickupSound();}
}
