package org.realisticworldgen.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ExplosionDamageCalculator;
import org.realisticworldgen.fabric.VolcanicBombEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Vanilla tests silence after exploding, just before choosing the packet's optional sound. */
@Mixin(ServerLevel.class)
abstract class BombImpactSoundMixin {
    @ModifyExpressionValue(method = "explode", require = 1, allow = 1,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;isSilent()Z"))
    private boolean realisticWorldgen$impact(boolean silent, Entity source, DamageSource damage,
            ExplosionDamageCalculator calculator, double x, double y, double z,
            @Local(argsOnly = true) Holder<SoundEvent> sound) {
        return silent || source instanceof VolcanicBombEntity bomb && sound == SoundEvents.GENERIC_EXPLODE
                && bomb.repeatImpact((ServerLevel)(Object)this, x, y, z);
    }
}
