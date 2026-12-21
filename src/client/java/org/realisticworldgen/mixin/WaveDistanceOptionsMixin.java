package org.realisticworldgen.mixin;

import net.minecraft.client.Options;
import org.realisticworldgen.client.ParticleSettings;
import org.realisticworldgen.client.clouds.CloudOptions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Additional visual settings for the planet client. */
@Mixin(Options.class)
public class WaveDistanceOptionsMixin {
    @Inject(method="processDumpedOptions",at=@At("TAIL"))
    private void realistic_worldgen$waveDistance(@Coerce Object access,CallbackInfo info) {
        ParticleSettings.process(access);
        CloudOptions.process(access);
        org.realisticworldgen.client.FogDensityOption.process(access);
        org.realisticworldgen.client.season.SeasonalLeafColors.process(access);
    }
}
