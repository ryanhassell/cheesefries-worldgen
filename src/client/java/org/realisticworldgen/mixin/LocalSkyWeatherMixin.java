package org.realisticworldgen.mixin;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import org.realisticworldgen.client.AtmosphereSky;
import org.realisticworldgen.client.LocalWeatherView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Feeds the client's eased local storm to vanilla's own rain and thunder levels while a fresh server sample holds.
 *
 *  Vanilla reads these two levels through {@code WeatherAttributes} for the sky colour, sky light and stars, and through
 *  the fog environment for the fog, so answering here darkens all of them for a local storm. Only {@link ClientLevel}
 *  is affected, and {@link LocalWeatherView#vanillaRainLevel} reads the untouched global value where the client keeps it. */
@Mixin(Level.class)
public class LocalSkyWeatherMixin {
    @Inject(method="getRainLevel(F)F",at=@At("HEAD"),cancellable=true)
    private void realistic_worldgen$skyRain(float partialTick,CallbackInfoReturnable<Float> info) {
        Object self=this;
        if(!(self instanceof ClientLevel level)||LocalWeatherView.readingVanilla())return;
        if(AtmosphereSky.active(level)){info.setReturnValue(AtmosphereSky.rainLevel());return;}
        if(LocalWeatherView.hasAuthoritativeSample(level))info.setReturnValue(LocalWeatherView.skyRain(level,0));
    }

    /** A dry overcast greys the sky without switching on precipitation at the camera. */
    @Inject(method="isRaining()Z",at=@At("HEAD"),cancellable=true)
    private void realistic_worldgen$skyRaining(CallbackInfoReturnable<Boolean> info) {
        Object self=this;
        if(!(self instanceof ClientLevel level)||LocalWeatherView.readingVanilla()||!AtmosphereSky.active(level))return;
        info.setReturnValue(level.canHaveWeather()&&AtmosphereSky.raining());
    }

    /** Level.isRainingAt also goes through here. The biome cannot tell which phase is reaching this block. */
    @Inject(method="precipitationAt",at=@At("HEAD"),cancellable=true)
    private void realistic_worldgen$column(BlockPos pos,CallbackInfoReturnable<Biome.Precipitation> info) {
        Object self=this;
        if(!(self instanceof ClientLevel level)||LocalWeatherView.readingVanilla()||!AtmosphereSky.active(level))return;
        info.setReturnValue(AtmosphereSky.precipitationAt(level,pos));
    }

    @Inject(method="getThunderLevel(F)F",at=@At("HEAD"),cancellable=true)
    private void realistic_worldgen$skyThunder(float partialTick,CallbackInfoReturnable<Float> info) {
        Object self=this;
        if(!(self instanceof ClientLevel level)||LocalWeatherView.readingVanilla())return;
        if(AtmosphereSky.active(level)){info.setReturnValue(AtmosphereSky.thunderLevel());return;}
        if(LocalWeatherView.hasAuthoritativeSample(level))info.setReturnValue(LocalWeatherView.skyThunder(level,0));
    }
}
