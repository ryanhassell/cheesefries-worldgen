package org.realisticworldgen.mixin;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.realisticworldgen.fabric.SilverContent;
import org.realisticworldgen.fabric.SilverMark;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(LivingEntity.class)
public abstract class SilverMarkMixin {
    // Intentionally transient. No saved effects, attacker references, or per-tick work.
    @Unique private long realisticWorldgen$silverUntil;

    // Vanilla has already settled armor, effects and absorption and returned for zero loss.
    // Modify its float argument before both the combat log and the health subtraction read it.
    @ModifyVariable(method = "actuallyHurt(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/damagesource/DamageSource;F)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;getCombatTracker()Lnet/minecraft/world/damagesource/CombatTracker;"),
            argsOnly = true, ordinal = 0, require = 1, allow = 1)
    private float realisticWorldgen$silver(float loss, ServerLevel level, DamageSource source) {
        if (!(loss > 0) || !Float.isFinite(loss)) return loss;
        boolean silver = SilverMark.silverHit(source);
        if (!silver && realisticWorldgen$silverUntil == 0) return loss;
        var target = (LivingEntity)(Object)this;
        long now = level.getGameTime();
        var mark = SilverMark.hit(now, realisticWorldgen$silverUntil, SilverContent.isBane(target.getType()), silver);
        realisticWorldgen$silverUntil = mark.deadline(now);
        if (mark == SilverMark.MARK) {
            level.sendParticles(ParticleTypes.WAX_OFF, target.getX(), target.getY(0.65), target.getZ(),
                    7, 0.25, 0.18, 0.25, 0.03);
        }
        return mark.damage(loss);
    }
}
