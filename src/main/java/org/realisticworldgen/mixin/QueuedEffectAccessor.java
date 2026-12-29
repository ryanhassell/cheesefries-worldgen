package org.realisticworldgen.mixin;

import net.minecraft.world.effect.MobEffectInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Vanilla's effect copy constructor drops a queued weaker effect. */
@Mixin(MobEffectInstance.class)
public interface QueuedEffectAccessor {
    @Accessor("hiddenEffect")
    MobEffectInstance realisticWorldgen$queuedEffect();
}
