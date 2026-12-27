package org.realisticworldgen.mixin;

import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.core.particles.ParticleOptions;
import org.realisticworldgen.client.ParticleSettings;
import org.realisticworldgen.client.TornadoParticles;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Applies the Video Settings particle switches at the one creation gate shared by local and server-sent particles. */
@Mixin(ParticleEngine.class)
public class ParticleEngineMixin {
    @Inject(method="clearParticles()V",at=@At("TAIL"),require=1,allow=1)
    private void realistic_worldgen$clearDebris(CallbackInfo info) {
        TornadoParticles.clearCounters();
    }

    @Inject(method="createParticle",at=@At("HEAD"),cancellable=true)
    private void realistic_worldgen$particleSetting(ParticleOptions options,double x,double y,double z,double dx,double dy,double dz,
                                                     CallbackInfoReturnable<Particle> info) {
        if(!ParticleSettings.enabled(options.getType())) info.setReturnValue(null);
    }
}
