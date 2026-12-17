package org.realisticworldgen.mixin;

import net.minecraft.world.entity.LivingEntity;
import org.realisticworldgen.fabric.SodaLakeWater;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** R230. Soda lake water harms what is in it: see {@link SodaLakeWater}. At the end of the base tick, after the entity's
 *  water state and effects have been ticked, so an effect refreshed here is ticked from its full duration next tick. */
@Mixin(LivingEntity.class)
public abstract class PlanetSodaWaterMixin {
    @Inject(method="baseTick",at=@At("TAIL"))
    private void realisticWorldgen$sodaLakeWater(CallbackInfo info) {SodaLakeWater.tick((LivingEntity)(Object)this);}
}
