package org.realisticworldgen.mixin;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.Level;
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

    /** WX-3: vanilla's {@code isRaining()} is {@code canHaveWeather() && getRainLevel(1) > 0.2} (26.3 bytecode), and {@code isRainingAt} reaches it
     *  through {@code precipitationAt}. The sky rain level above carries the overcast's grey, so on a planet client the answer comes from the
     *  shown rain instead: a dry deck greys the sky without making puddles, drips or the after-rain look believe it is raining. */
    @Inject(method="isRaining()Z",at=@At("HEAD"),cancellable=true)
    private void realistic_worldgen$skyRaining(CallbackInfoReturnable<Boolean> info) {
        Object self=this;
        if(!(self instanceof ClientLevel level)||LocalWeatherView.readingVanilla()||!AtmosphereSky.active(level))return;
        info.setReturnValue(level.canHaveWeather()&&AtmosphereSky.raining());
    }

    @Inject(method="getThunderLevel(F)F",at=@At("HEAD"),cancellable=true)
    private void realistic_worldgen$skyThunder(float partialTick,CallbackInfoReturnable<Float> info) {
        Object self=this;
        if(!(self instanceof ClientLevel level)||LocalWeatherView.readingVanilla())return;
        if(AtmosphereSky.active(level)){info.setReturnValue(AtmosphereSky.thunderLevel());return;}
        if(LocalWeatherView.hasAuthoritativeSample(level))info.setReturnValue(LocalWeatherView.skyThunder(level,0));
    }
}
