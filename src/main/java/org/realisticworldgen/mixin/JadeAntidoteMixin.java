package org.realisticworldgen.mixin;

import net.minecraft.core.Holder;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import org.realisticworldgen.fabric.OpalExperiment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntity.class)
abstract class JadeAntidoteMixin {
    @Shadow public abstract boolean hasEffect(Holder<MobEffect> effect);

    // Reject new doses, including refreshes. Existing Poison keeps its own timer.
    @Inject(method = "canBeAffected(Lnet/minecraft/world/effect/MobEffectInstance;)Z",
            at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void realisticWorldgen$antidote(MobEffectInstance incoming, CallbackInfoReturnable<Boolean> result) {
        if (incoming.is(MobEffects.POISON) && hasEffect(OpalExperiment.antidote())) result.setReturnValue(false);
    }
}
