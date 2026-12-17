package org.realisticworldgen.mixin;

import net.minecraft.world.entity.LivingEntity;
import org.realisticworldgen.fabric.SpringWater;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** R231. A hot spring's water heals what bathes in it: see {@link SpringWater}. At the end of the base tick, after the
 *  entity's water state and effects have been ticked, so an effect refreshed here is ticked from its full duration next
 *  tick — the same place and for the same reason as R230's {@link PlanetSodaWaterMixin}, whose harm this is the
 *  counterpart of. */
@Mixin(LivingEntity.class)
public abstract class PlanetSpringWaterMixin {
    @Inject(method="baseTick",at=@At("TAIL"))
    private void realisticWorldgen$hotSpringWater(CallbackInfo info) {SpringWater.tick((LivingEntity)(Object)this);}
}
