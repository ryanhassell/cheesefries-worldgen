package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.function.Supplier;

/** Vanilla's own global rain and thunder cycle is held clear on planet levels. The coherent local storm field is the
 *  only weather there, so vanilla no longer darkens the sky or throws lightning from a clear local sky. Other
 *  dimensions keep vanilla behaviour. The stored WeatherData is cleared once when a planet level loads, through the
 *  same calls vanilla's own reset makes; after that each planet level's rain and thunder levels are held at zero. */
public final class PlanetGlobalWeather {
    private PlanetGlobalWeather() {}

    public static boolean isPlanet(Level level) {
        return level instanceof ServerLevel server&&server.getChunkSource().getGenerator() instanceof PlanetChunkGenerator;
    }

    /** Once, when a level loads. Vanilla restores rain and thunder from the stored WeatherData when the level is built,
     *  before anything else runs, so this is where the stale levels and stored flags are cleared. */
    public static void onLoad(ServerLevel level) {
        if(!isPlanet(level)) return;
        hold(level);
        level.resetWeatherCycle();
        RealisticWorldgen.LOGGER.info("[realistic_worldgen] vanilla global weather held clear in planet dimension {}",
                level.dimension().identifier());
    }

    /** In place of vanilla's per-tick advance on a planet level: rain and thunder stay at zero. */
    public static void hold(ServerLevel level) {
        level.setRainLevel(0F);
        level.setThunderLevel(0F);
    }

    /** Liquid or snow falling on a column of a planet level, for readers that ask every tick (vanilla's
     *  Level.isRainingAt and precipitationAt): none under a roof, otherwise the steady phase of the column: the coherent
     *  cell's in legacy mode, and in atmosphere mode (P2-8) the live atmosphere's rain or snow over the chunk column
     *  (RAIN when its rain intensity exceeds 0.05 and is the larger, SNOW likewise), cached by chunk and ground height for 10 ticks.
     *  Both switch at {@link PlanetBlockPrecipitation#steady}, the one choke point that {@link #precipitatingOver} and the
     *  fire and local-rain mixins read too. Vanilla snow placement is off on planet levels, so SNOW changes no blocks. */
    public static Biome.Precipitation precipitationAt(ServerLevel level,BlockPos pos) {
        if(!(level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator)) return Biome.Precipitation.NONE;
        return exposed(open(level,pos),()->PlanetBlockPrecipitation.steady(level,generator.model(),pos));
    }

    /** Rain or snow falling over a column, for readers that sit under a roof or a leaf canopy and so must not ask their
     *  own sheltered block: squirrels, penguins and frost flowers. On planet levels this answers from the local cell
     *  alone, with no roof test, because the storm is above the column even where the reader is sheltered. Other levels
     *  keep vanilla's flag, which is also true during snowfall. */
    public static boolean precipitatingOver(Level level,BlockPos pos) {
        if(!(level instanceof ServerLevel server)||!(server.getChunkSource().getGenerator() instanceof PlanetChunkGenerator generator))
            return level.isRaining();
        return PlanetBlockPrecipitation.steady(server,generator.model(),pos)!=Biome.Precipitation.NONE;
    }

    /** Whether the sky reaches a column: sky light and the motion-blocking heightmap agree with vanilla's own
     *  precipitationAt. Glass and bars let light through but still block motion, so a greenhouse is roofed. */
    static boolean open(ServerLevel level,BlockPos pos) {
        return level.canSeeSky(pos)&&Heights.free(level,Heightmap.Types.MOTION_BLOCKING,pos.getX(),pos.getZ())<=pos.getY();
    }

    static Biome.Precipitation exposed(boolean canSeeSky,Supplier<Biome.Precipitation> local) {
        return canSeeSky?local.get():Biome.Precipitation.NONE;
    }
}
