package org.realisticworldgen.mixin;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Calls the protected, overridable {@code LivingEntity.getWaterSlowDown()} (0.8 by default) that
 * {@code travelInWater} reads as its post-move drag, so the push law uses the same factor the entity will really get.
 */
@Mixin(LivingEntity.class)
public interface LivingEntityWaterDragInvoker {
    @Invoker("getWaterSlowDown") float realisticWorldgen$waterSlowDown();
}
