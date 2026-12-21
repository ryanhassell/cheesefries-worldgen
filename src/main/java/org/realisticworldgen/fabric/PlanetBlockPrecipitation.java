package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;

/** Local storm phase for vanilla blocks that react to precipitation, such as cauldrons. Snow blocks have a separate
 *  persisted SWE owner and are never placed by this adapter. The answer is the atmosphere's column at the block
 *  ({@link AtmosphereWeatherAdapter#column}, cached by chunk and ground height for 10 ticks).
 *
 *  Two answers come from the same column. {@link #at} is the stochastic one for random block ticks: a column
 *  rains with probability equal to its visibility. {@link #steady} is the one for readers that ask every tick (entity
 *  rain checks, fire, the HappyGhast heal): it never rolls, so it cannot flip from one tick to the next. */
public final class PlanetBlockPrecipitation {
    private static final long EVENT_SALT=0x50a11c7e43d28b91L;

    private PlanetBlockPrecipitation() {}

    static void register() {ServerLevelEvents.UNLOAD.register((server,level)->AtmosphereWeatherAdapter.forgetLevel(level));}

    /** Stochastic: each position and game tick rolls its own occurrence, for random block ticks. */
    public static Biome.Precipitation at(ServerLevel level,PlanetModel model,BlockPos pos) {
        var clock=WeatherClockService.observe(level);
        var column=AtmosphereWeatherAdapter.column(level,model,pos,clock);
        return roll(column,Noise.unit(Noise.mix(model.seed^pos.asLong()^level.getGameTime()*EVENT_SALT)));
    }

    /** The stochastic answer for one column and one occurrence roll in 0..1: dry unless the column's phase is wet and the
     *  roll falls under its visibility. */
    static Biome.Precipitation roll(AtmosphereWeatherAdapter.Column column,double occurrence) {
        var phase=AtmosphereWeatherAdapter.phase(column);
        if(phase==Biome.Precipitation.NONE||occurrence>=column.visibility())return Biome.Precipitation.NONE;
        return phase;
    }

    /** Steady: the same answer for every tick of a cached window, with no roll. */
    public static Biome.Precipitation steady(ServerLevel level,PlanetModel model,BlockPos pos) {
        var clock=WeatherClockService.observe(level);
        return AtmosphereWeatherAdapter.phase(AtmosphereWeatherAdapter.column(level,model,pos,clock));
    }
}
