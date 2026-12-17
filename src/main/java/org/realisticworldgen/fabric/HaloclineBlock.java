package org.realisticworldgen.fabric;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BucketPickup;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import java.util.Optional;

/** R275. The halocline: the layer where the fresh ground water floating on a karst coast meets the salt water standing
 *  under it, and the whole point of an anchialine cave.
 *
 *  WHAT IT IS. Two waters of different density do not mix; they meet across a band a metre or two deep in which the one
 *  grades into the other, and because their refractive indices differ that band is VISIBLE. A diver swimming down at
 *  Dos Ojos sees what looks like the underside of a second water surface over him, oily and shivering, and swimming up
 *  through it sees the same thing as a milky floor; while he is in it his own hands go out of focus.
 *
 *  So it is a block, not a marker. Its fluid is a water source, always, so a swimmer swims straight through it and
 *  breathes in it as in any water, and its shape is empty, so nothing about it stops or snags. What it does is draw
 *  itself: a translucent, faintly silvered volume whose faces are drawn wherever it meets anything that is not another
 *  block of halocline ({@link #skipRendering}), which is every face where it meets the fresh water above, the salt water
 *  below and the air of a chamber it rises into. The layer is therefore one sheet, seen from above and from below, and the
 *  one block of thickness it usually has is the blur across it.
 *
 *  Where it lies is not this block's business but {@code AnchialineCaves}': the fresh lens thickens inland from nothing at
 *  the shore, so the sheet slopes and wanders and is never a plane (R168). */
public final class HaloclineBlock extends Block implements BucketPickup {

    public HaloclineBlock(Properties properties) {super(properties);}
    @Override protected FluidState getFluidState(BlockState state) {return Fluids.WATER.getSource(false);}
    /** Nothing to aim at or bump into: the layer is swum through. */
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context) {return Shapes.empty();}
    /** Only the faces between two blocks of the layer are dropped, so the sheet has a top and an underside and the water
     *  on each side of it is seen through its own face of it. */
    @Override protected boolean skipRendering(BlockState state,BlockState neighbor,Direction direction) {
        return neighbor.is(this)||super.skipRendering(state,neighbor,direction);
    }
    @Override protected float getShadeBrightness(BlockState state,BlockGetter level,BlockPos pos) {return 1;}
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,BlockPos pos,Direction direction,
                                               BlockPos neighbourPos,BlockState neighbourState,RandomSource random) {
        ticks.scheduleTick(pos,Fluids.WATER,Fluids.WATER.getTickDelay(level));
        return super.updateShape(state,level,ticks,pos,direction,neighbourPos,neighbourState,random);
    }
    /** A bucket takes up water: what is in it is water, and the layer is where two of them meet and not a substance. */
    @Override public ItemStack pickupBlock(LivingEntity user,LevelAccessor level,BlockPos pos,BlockState state) {
        level.setBlock(pos,Blocks.AIR.defaultBlockState(),Block.UPDATE_ALL_IMMEDIATE);
        return new ItemStack(Items.WATER_BUCKET);
    }
    @Override public Optional<SoundEvent> getPickupSound() {return Fluids.WATER.getPickupSound();}
}
