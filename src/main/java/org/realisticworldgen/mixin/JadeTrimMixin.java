package org.realisticworldgen.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import org.realisticworldgen.fabric.TrimBonuses;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(LivingEntity.class)
public abstract class JadeTrimMixin {
    // The one-argument overload delegates here. Leave active and pre-layered effects intact.
    @ModifyVariable(method = "addEffect(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/entity/Entity;)Z",
            at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 1, allow = 1)
    private MobEffectInstance realisticWorldgen$jade(MobEffectInstance dose) {
        if (!((Object)this instanceof ServerPlayer player) || !dose.is(MobEffects.POISON)
                || player.getEffect(MobEffects.POISON) == dose
                || ((QueuedEffectAccessor)(Object)dose).realisticWorldgen$queuedEffect() != null) return dose;
        return TrimBonuses.jadePoison(dose, player::getItemBySlot);
    }
}
