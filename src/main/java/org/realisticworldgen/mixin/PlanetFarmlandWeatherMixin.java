package org.realisticworldgen.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.FarmlandBlock;
import org.realisticworldgen.fabric.PlanetFarmlandWeather;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Farmland on planet levels follows the coherent local rain cell rather than the dimension-wide vanilla rain flag. */
@Mixin(FarmlandBlock.class)
public abstract class PlanetFarmlandWeatherMixin {
    @Redirect(method="randomTick",at=@At(value="INVOKE",
            target="Lnet/minecraft/server/level/ServerLevel;isRainingAt(Lnet/minecraft/core/BlockPos;)Z"))
    private boolean realisticWorldgen$localRainHydratesFarmland(ServerLevel level,BlockPos pos) {
        return PlanetFarmlandWeather.isRainingAt(level,pos);
    }
}
