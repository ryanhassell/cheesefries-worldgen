package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereWeatherAdapter;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.atmosphere.*;

import static net.minecraft.world.level.biome.Biome.Precipitation.*;
import static org.junit.jupiter.api.Assertions.*;

class BackgroundPrecipitationTests {
    @Test void aSummitCanSeeSnowInARegionalRainField() {
        check(-8184, 8, 263, true);
    }

    @Test void aValleyCanSeeRainInARegionalSnowField() {
        check(8184, -8, 63, false);
    }

    private static void check(int x, int z, int ground, boolean warm) {
        var grid = new AtmosGrid(1, 32, 512, 4, 16384, PlanetConfig.Topology.WRAPPED);
        var timeline = new AtmosphereTimeline();
        var frames = new WeatherFrame[5];
        for (int step = 0; step < frames.length; step++) {
            var state = new AtmosState(step, 100, grid.count());
            var d = new AtmosDiagnostics(grid.count());
            for (int i = 0; i < grid.count(); i++) {
                state.ts[i] = warm ? 9 : -9;
                state.ta[i] = warm ? -10 : -18;
                d.tDay[i] = warm ? -6 : -9;
                d.hMeanY[i] = warm ? 63 : 263;
                d.rainFrac[i] = warm ? 1 : 0;
                d.precip[i] = .013f;
            }
            var f = FrameQuantizer.build(state, d, grid, 847, .375f, .25f, 0);
            frames[step] = f;
            int cx = f.globalColumnOf(x), cz = f.globalRowOf(z);
            var bytes = WindowCodec.encode(WeatherFrame.packetWindow(f, cx, cz), FarWindow.of(f, cx, cz),
                    new WindowCodec.Clock(0, 0, 1));
            assertTrue(timeline.tryOfferWindow(0, WindowCodec.decode(bytes)));
        }
        var probe = new AtmosphereTimeline.Probe(x, ground + 1, z, ground);
        timeline.advance(0, probe, probe);
        var now = timeline.advance(250, probe, probe);
        var full = WeatherSampler.sample(frames[2], frames[3], x, ground + 1, z, ground, 250, null);
        var server = AtmosphereWeatherAdapter.phase(AtmosphereWeatherAdapter.columnOf(full, 1));
        assertEquals(warm ? SNOW : RAIN, server);
        var pos = new BlockPos(x - 7, 350, z + 6);
        assertEquals(server, new ClientRainColumns().phase(now.sourceId(), now.generation(), 250, pos,
                (cx, cz) -> timeline.sampleAt(cx, ground + 1, cz, ground, 0, null)));
        assertEquals(server, AtmosphereSky.backgroundPhase(now, x, z, ground + 1, ground));
        assertEquals(server, AtmosphereSky.backgroundPhase(now, x, z, pos.getY(), ground));
        assertEquals(warm ? RAIN : SNOW, AtmosphereSky.backgroundPhase(now, x, z, pos.getY(), Double.NaN));
    }
}
