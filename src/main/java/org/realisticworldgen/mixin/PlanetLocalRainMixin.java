package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import org.realisticworldgen.fabric.PlanetGlobalWeather;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** On planet levels, rain and precipitation at a position come from the coherent local storm cell, not from vanilla's
 *  dimension-wide flag. Riptide, fire extinguishing, enderman water damage, sun burning, leaf drips and fishing all read
 *  these two methods every tick, so both answers are the steady ones and do not flicker. Other levels keep vanilla.
 *  Vanilla's own isRainingAt is precipitationAt == RAIN, and it is answered the same way here. */
@Mixin(Level.class)
public abstract class PlanetLocalRainMixin {
    @Inject(method="isRainingAt",at=@At("HEAD"),cancellable=true)
    private void realisticWorldgen$localRainingAt(BlockPos pos,CallbackInfoReturnable<Boolean> cir) {
        var self=(Level)(Object)this;
        if(self instanceof ServerLevel level&&PlanetGlobalWeather.isPlanet(level))
            cir.setReturnValue(PlanetGlobalWeather.precipitationAt(level,pos)==Biome.Precipitation.RAIN);
    }

    @Inject(method="precipitationAt",at=@At("HEAD"),cancellable=true)
    private void realisticWorldgen$localPrecipitationAt(BlockPos pos,CallbackInfoReturnable<Biome.Precipitation> cir) {
        var self=(Level)(Object)this;
        if(self instanceof ServerLevel level&&PlanetGlobalWeather.isPlanet(level))
            cir.setReturnValue(PlanetGlobalWeather.precipitationAt(level,pos));
    }
}
