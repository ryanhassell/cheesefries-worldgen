package org.realisticworldgen.mixin;

import net.minecraft.server.level.ServerLevel;
import org.realisticworldgen.fabric.PlanetGlobalWeather;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Vanilla's hidden global rain and thunder cycle never advances on a planet level. Local storms are the only weather
 *  there; the cancelled advance would otherwise set the sky colour and throw lightning from a clear local sky. */
@Mixin(ServerLevel.class)
public abstract class PlanetGlobalWeatherMixin {
    @Inject(method="advanceWeatherCycle",at=@At("HEAD"),cancellable=true)
    private void realisticWorldgen$holdVanillaWeatherClear(CallbackInfo ci) {
        var level=(ServerLevel)(Object)this;
        if(PlanetGlobalWeather.isPlanet(level)) {
            PlanetGlobalWeather.hold(level);
            ci.cancel();
        }
    }
}
