package org.realisticworldgen.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.FireBlock;
import org.realisticworldgen.fabric.PlanetGlobalWeather;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Fire on planet levels is put out and held back by the local storm, not by vanilla's dimension flag. FireBlock.tick
 *  gates both its burn-out and its spread suppression on ServerLevel.isRaining() and then asks isNearRain, which reads
 *  Level.isRainingAt at the fire and its neighbours. On a planet the outer gate is open, so the local answer decides.
 *  Other levels keep vanilla. */
@Mixin(FireBlock.class)
public abstract class PlanetFireWeatherMixin {
    @Redirect(method="tick",at=@At(value="INVOKE",target="Lnet/minecraft/server/level/ServerLevel;isRaining()Z"))
    private boolean realisticWorldgen$localRainGatesFire(ServerLevel level) {
        return PlanetGlobalWeather.isPlanet(level)||level.isRaining();
    }
}
