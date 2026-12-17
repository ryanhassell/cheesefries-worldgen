package org.realisticworldgen.mixin;

import net.minecraft.client.Options;
import org.realisticworldgen.client.ParticleSettings;
import org.realisticworldgen.client.WaveDistance;
import org.realisticworldgen.client.clouds.CloudOptions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** R379. The wave distance is one of the game's own options: every visit the options make to their list -- loading
 *  options.txt, saving it, dumping it into a crash report -- visits it too.
 *
 *  The visitor's type is package-private to the options class, so the handler takes it as what it certainly is, an
 *  Object, and {@link WaveDistance#process} calls its one method. Nothing vanilla does is changed or cancelled. */
@Mixin(Options.class)
public class WaveDistanceOptionsMixin {
    @Inject(method="processDumpedOptions",at=@At("TAIL"))
    private void realistic_worldgen$waveDistance(@Coerce Object access,CallbackInfo info) {
        WaveDistance.process(access);
        ParticleSettings.process(access);
        CloudOptions.process(access);
        org.realisticworldgen.client.FogDensityOption.process(access);
        org.realisticworldgen.client.season.SeasonalLeafColors.process(access);
    }
}
