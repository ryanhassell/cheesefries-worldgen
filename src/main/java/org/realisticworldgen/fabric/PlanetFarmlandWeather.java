package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;

/** Lets farmland consume the same local liquid-precipitation event as other weather-sensitive blocks. Farmland is read in
 *  a random tick, so it keeps the stochastic local answer and does not need the steady one. */
public final class PlanetFarmlandWeather {
    private PlanetFarmlandWeather() {}

    public static boolean isRainingAt(ServerLevel level,BlockPos pos) {
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))
            return level.isRainingAt(pos);
        return hydrates(PlanetGlobalWeather.open(level,pos),PlanetBlockPrecipitation.at(level,generator.model(),pos));
    }

    static boolean hydrates(boolean exposed,Biome.Precipitation precipitation) {
        return exposed&&precipitation==Biome.Precipitation.RAIN;
    }
}
