package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereWeatherAdapter;
import org.realisticworldgen.planet.atmosphere.WeatherSample;

import static net.minecraft.world.level.biome.Biome.Precipitation.*;
import static org.junit.jupiter.api.Assertions.*;

class ClientRainColumnsTests {
    private final ClientRainColumns columns = new ClientRainColumns();
    private final WeatherSample weather = new WeatherSample();
    private final BlockPos home = new BlockPos(-1, 90, -16);
    private int reads;

    private Biome.Precipitation phase(long source, long generation, long game, BlockPos pos) {
        return columns.phase(source, generation, game, pos, 89, (x, z, ground) -> {
            reads++;
            assertEquals(Math.floorDiv(pos.getX(), 16) * 16 + 8, x);
            assertEquals(Math.floorDiv(pos.getZ(), 16) * 16 + 8, z);
            return weather;
        });
    }

    @Test void sameColumnSharesPhaseUntilServerRefresh() {
        weather.rainIntensity = .6f;
        assertEquals(RAIN, phase(1, 1, 0, home));
        weather.snowIntensity = .9f;
        assertEquals(RAIN, phase(1, 1, AtmosphereWeatherAdapter.CACHE_TICKS - 1, new BlockPos(-16, 300, -1)));
        assertEquals(1, reads);
        assertEquals(SNOW, phase(1, 1, AtmosphereWeatherAdapter.CACHE_TICKS, home));
        assertEquals(2, reads);
    }

    @Test void chunkBoundariesAndOppositeSignsKeepSeparateStorms() {
        weather.rainIntensity = .04f;
        assertEquals(NONE, phase(1, 1, 0, home));
        weather.rainIntensity = .6f;
        assertEquals(RAIN, phase(1, 1, 0, home.east()));
        weather.snowIntensity = .7f;
        assertEquals(SNOW, phase(1, 1, 0, home.north()));
        assertEquals(NONE, phase(1, 1, 0, home));
        assertEquals(3, reads);
    }

    @Test void changeOfSourceGenerationOrWorldDropsCachedAnswers() {
        weather.snowIntensity = .3f;
        assertEquals(SNOW, phase(1, 1, 0, home));
        weather.rainIntensity = .3f;
        assertEquals(RAIN, phase(1, 2, 0, home));
        weather.rainIntensity = weather.snowIntensity = 0;
        assertEquals(NONE, phase(2, 2, 0, home));
        columns.clear();
        weather.rainIntensity = .6f;
        assertEquals(RAIN, phase(2, 2, 0, home));
        assertEquals(4, reads);
    }
}
