package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.LeadBoots;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
abstract class LeadBootsWaterMixin {
    // The gravity result comes after move(). Keep the original immutable position only for this call.
    @Inject(method="travelInWater(Lnet/minecraft/world/phys/Vec3;DZD)V",at=@At("HEAD"),require=1,allow=1)
    private void realisticWorldgen$waterStart(CallbackInfo ci,@Share("waterStart") LocalRef<Vec3> start) {
        start.set(((LivingEntity)(Object)this).position());
    }

    @ModifyExpressionValue(method="travelInWater(Lnet/minecraft/world/phys/Vec3;DZD)V",require=1,allow=1,
            at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/LivingEntity;getFluidFallingAdjustedMovement(DZLnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 realisticWorldgen$leadBoots(Vec3 movement,@Share("waterStart") LocalRef<Vec3> start) {
        return LeadBoots.waterMovement((LivingEntity)(Object)this,movement,start.get());
    }
}
