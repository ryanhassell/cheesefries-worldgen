package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereWeatherAdapter;
import org.realisticworldgen.fabric.RainPuddlePolicy;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.atmosphere.*;

import static net.minecraft.world.level.biome.Biome.Precipitation.*;
import static org.junit.jupiter.api.Assertions.*;

class BackgroundPrecipitationTests {
    @Test void aLeafBeyondTheOlderWindowCannotBorrowRainDuringHandover() {
        var grid = new AtmosGrid(1, 32, 512, 4, 16384, PlanetConfig.Topology.BOUNDED);
        var d = new AtmosDiagnostics(grid.count());
        var first = new AtmosState(1, 100, grid.count());
        var next = new AtmosState(2, 100, grid.count());
        java.util.Arrays.fill(first.ts, 20);
        java.util.Arrays.fill(next.ts, 20);
        java.util.Arrays.fill(d.precip, .033f);
        java.util.Arrays.fill(d.rainFrac, 1);
        var a = WeatherFrame.packetWindow(FrameQuantizer.build(first, d, grid, 847, 0, .5f, 0), 16, 16);
        var b = WeatherFrame.packetWindow(FrameQuantizer.build(next, d, grid, 847, 0, .5f, 0), 17, 16);
        var eye = AtmosphereNow.EMPTY.camera();
        var now = new AtmosphereNow(true, 847, 1, 150, 150, 0, 1, 1, false, a, b, .5, 0,
                eye, eye, java.util.List.of(), java.util.List.of());
        int edge = (int) (a.blockX(a.originX()) + (a.cellsX() - .5) * a.cellWidth());
        var leaf = new BlockPos(edge, 70, 8);
        assertTrue(CameraRain.covered(now, edge - .5, 8.5));
        assertEquals(RAIN, AtmosphereSky.backgroundPhase(now, edge - 8, 8, 71, 63));
        assertFalse(CameraRain.covered(now, edge + .5, 8.5));
        try {
            AtmosphereView.publishForTest(now, edge - .5, 70, 8.5);
            // Null level enforces rejection before any terrain read, on either thread.
            assertEquals(NONE, AtmosphereSky.precipitationAt(null, leaf.above()));
        } finally {
            AtmosphereView.forget();
        }
    }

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
        assertEquals(server, new ClientRainColumns().phase(now.sourceId(), now.generation(), 250, pos, ground,
                (cx, cz, surface) -> timeline.sampleAt(cx, surface + 1, cz, surface, 0, null)));
        assertEquals(server, AtmosphereSky.backgroundPhase(now, x, z, ground + 1, ground));
        assertEquals(server, AtmosphereSky.backgroundPhase(now, x, z, pos.getY(), ground));
        assertEquals(warm ? RAIN : SNOW, AtmosphereSky.backgroundPhase(now, x, z, pos.getY(), Double.NaN));
    }

    @Test void oneChunkCanStraddleTheSnowlineInEitherHemisphere() {
        var grid = new AtmosGrid(1, 32, 512, 4, 16384, PlanetConfig.Topology.WRAPPED);
        var state = new AtmosState(100, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        for (int i = 0; i < grid.count(); i++) {
            state.ts[i] = 3;
            state.ta[i] = -20;
            d.tDay[i] = -6;
            d.hMeanY[i] = 96;
            d.rainFrac[i] = 1;
            d.precip[i] = .045f;
        }
        var full = FrameQuantizer.build(state, d, grid, 847, 0, .5f, 0);
        for (int z : new int[]{-1024, 1024}) {
            int cx = full.globalColumnOf(-8), cz = full.globalRowOf(z);
            var bytes = WindowCodec.encode(WeatherFrame.packetWindow(full, cx, cz), FarWindow.of(full, cx, cz),
                    new WindowCodec.Clock(0, 0, 1));
            var frame = WindowCodec.decode(bytes).near();
            var p = AtmosphereNow.EMPTY.camera();
            var now = new AtmosphereNow(true, 847, 1, 0, 10000, 0, 1, 1, false, frame, frame, 0, 0,
                    p, p, java.util.List.of(), java.util.List.of());
            for (int direction : new int[]{-1, 1}) {
                var columns = new ClientRainColumns();
                int[] reads = {0};
                ClientRainColumns.Reader reader = (x, row, ground) -> {
                    reads[0]++;
                    return WeatherSampler.sample(frame, frame, x, ground + 1, row, ground, 10000, null);
                };
                for (int i = 0; i < 16; i++) {
                    int offset = direction < 0 ? 15 - i : i;
                    int ground = 120 + offset;
                    var pos = new BlockPos(-16 + offset, 300, z + 5);
                    var local = WeatherSampler.sample(full, full, pos.getX() + .5, ground + 1, pos.getZ() + .5,
                            ground, 10000, null);
                    var expected = AtmosphereWeatherAdapter.phase(AtmosphereWeatherAdapter.columnOf(local, 1));
                    if (offset == 0) assertEquals(RAIN, expected);
                    if (offset == 15) assertEquals(SNOW, expected);
                    assertEquals(expected, columns.phase(847, 1, 0, pos, ground, reader));
                    assertEquals(expected, AtmosphereSky.backgroundPhase(now, -8, z + 8, 300, ground));
                    assertEquals(expected == RAIN, columns.impact(now, 1, pos, false, ground, reader));
                    boolean pool = RainPuddlePolicy.forms(local.rainIntensity, local.snowIntensity, true, true, true);
                    assertEquals(pool, columns.impact(now, 1, pos, true, ground, reader));
                }
                // Replace the receiving surface during the same 10-tick cache bucket.
                var site = new BlockPos(-16, 300, z + 5);
                assertEquals(SNOW, columns.phase(847, 1, 2, site, 135, reader));
                assertEquals(RAIN, columns.phase(847, 1, 3, site, 120, reader));
                assertEquals(16, reads[0]);
            }
        }
    }
}
