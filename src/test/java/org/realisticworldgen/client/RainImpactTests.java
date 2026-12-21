package org.realisticworldgen.client;

import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereWeatherAdapter;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.atmosphere.AtmosDiagnostics;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.AtmosphereNow;
import org.realisticworldgen.planet.atmosphere.ConvectiveCell;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;

import static net.minecraft.world.level.biome.Biome.Precipitation.RAIN;
import static org.junit.jupiter.api.Assertions.*;

class RainImpactTests {
    private final ClientRainColumns columns = new ClientRainColumns();
    private final BlockPos west = new BlockPos(-1, 97, 0);
    private final WeatherFrame frame = shower();
    private final WeatherSample scratch = new WeatherSample();
    private int reads;

    private static WeatherFrame shower() {
        var g = new AtmosGrid(1, 8, 512, 8, 4096, PlanetConfig.Topology.BOUNDED);
        var state = new AtmosState(100, 100, g.count());
        var d = new AtmosDiagnostics(g.count());
        Arrays.fill(state.ts, 20);
        Arrays.fill(state.ta, 4);
        Arrays.fill(d.tDay, 20);
        Arrays.fill(d.hMeanY, 96);
        Arrays.fill(d.rainFrac, 1);
        var c = new ConvectiveCell();
        c.id = 22;
        c.kind = ConvectiveCell.Kind.THUNDER;
        c.stage = ConvectiveCell.Stage.MATURE;
        c.life = 15000;
        c.age = 6400;
        c.r = c.rTarget = 650;
        c.x = 130;
        c.z = 8;
        c.vx = 5;
        c.w = 25;
        c.baseY = 204;
        c.topY = c.elY = 422;
        state.cells.add(c);
        d.setCoreRate(c.id, .002);
        return FrameQuantizer.build(state, d, g, 847, 0, .5f, 0);
    }

    private AtmosphereNow now(long generation, boolean held, double blend, double stale) {
        var point = AtmosphereNow.EMPTY.camera();
        return new AtmosphereNow(true, 847, generation, 0, 10000, blend, 1, stale, held, frame, frame, 0, 0,
                point, point, List.of(), List.of());
    }

    private WeatherSample sample(int x, int z, int ground) {
        reads++;
        scratch.rainIntensity = x < 0 ? .91f : 0;
        scratch.snowIntensity = 0;
        return scratch;
    }

    @Test void aRealMovingShaftStopsAtTheSameChunkAsTheBlockPhase() {
        var live = now(1, false, 0, 1);
        ClientRainColumns.Reader reader = (x, z, ground) -> {
            reads++;
            return WeatherSampler.sample(frame, frame, x, ground + 1, z, ground, 10000, null);
        };
        boolean wet = true;
        int edges = 0;
        for (int x = 0; x < 1024; x++) {
            var pos = new BlockPos(x, 97, 0);
            boolean impact = columns.impact(live, 1, pos, false, 96, reader);
            assertEquals(columns.phase(847, 1, 1, pos, 96, reader) == RAIN, impact);
            if (x == 0) assertTrue(impact);
            if (wet && !impact) edges++;
            wet = impact;
        }
        assertFalse(wet);
        assertTrue(edges > 0);
        assertEquals(64, reads);
    }

    @Test void cachedRainDoesNotFollowTheCameraAcrossDryColumnsOrNewWeather() {
        var live = now(1, false, 0, 1);
        for (int i = 0; i < 99; i++) {
            assertTrue(columns.impact(live, 0, west, false, 96, this::sample));
            assertFalse(columns.impact(live, 0, west.east(), false, 96, this::sample));
        }
        assertEquals(2, reads);
        assertTrue(columns.impact(live, 0, west, true, 96, this::sample));
        scratch.rainIntensity = 0;
        assertFalse(columns.impact(live, AtmosphereWeatherAdapter.CACHE_TICKS, west, false, 96, (x, z, ground) -> scratch));
        assertTrue(columns.impact(now(2, false, 0, 1), AtmosphereWeatherAdapter.CACHE_TICKS, west, false, 96, this::sample));
    }

    @Test void poolsNeedLocalDownpoursAndSnowCannotSplash() {
        int generation = 0;
        for (float[] pair : new float[][]{{.04f,0}, {.08f,0}, {.79f,0}, {.80f,0}, {.91f,.99f}, {0,1}, {.9f,.9f}}) {
            scratch.rainIntensity = pair[0];
            scratch.snowIntensity = pair[1];
            var live = now(++generation, false, 0, 1);
            assertEquals(pair[0] > .05 && pair[0] >= pair[1], columns.impact(live, 0, west, false, 96, (x, z, ground) -> scratch));
            assertEquals(pair[0] >= .8 && pair[0] > pair[1], columns.impact(live, 0, west, true, 96, (x, z, ground) -> scratch));
        }
    }

    @Test void noClampedOrHeldImpactsEvenOnACacheHit() {
        var live = now(1, false, 0, 1);
        assertTrue(columns.impact(live, 0, west, true, 96, this::sample));
        for (var missing : List.of(AtmosphereNow.EMPTY, now(1, true, 0, 1), now(1, false, .1, 1), now(1, false, 0, 0))) {
            assertFalse(columns.impact(missing, 0, west, false, 96, this::sample));
        }
        assertFalse(columns.impact(live, 0, west.west(2048), false, 96, this::sample));
        assertEquals(1, reads);
    }
}
