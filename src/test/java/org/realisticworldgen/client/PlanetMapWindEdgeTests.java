package org.realisticworldgen.client;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.atmosphere.*;

import static org.junit.jupiter.api.Assertions.*;

class PlanetMapWindEdgeTests {
    private static final int SIDE = 16384;

    // Cell columns/rows 8..24 fill the centre packet. A wind reversal lies just outside it.
    private static WeatherFrame field(int step, Topology topology, double motion) {
        var grid = new AtmosGrid(1, 32, 512, 1, SIDE, topology);
        var state = new AtmosState(step, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        d.motionScale = motion;
        Arrays.fill(d.hMeanY, 64);
        Arrays.fill(d.tDay, 18);
        Arrays.fill(state.ts, 18);
        for (int z = 0; z < 32; z++) for (int x = 0; x < 32; x++)
            d.windX[z * 32 + x] = x >= 8 && x <= 24 && z >= 8 && z <= 24
                    ? (motion == 3 ? 43.2f : 4.32f) : -25.2f;
        return FrameQuantizer.build(state, d, grid, 847, 0, 0, 0);
    }

    private static WeatherFrame packet(WeatherFrame full, int cx, int cz) {
        var bytes = WindowCodec.encode(WeatherFrame.packetWindow(full, cx, cz), null, new WindowCodec.Clock(0, 0, 1));
        return WindowCodec.decode(bytes, full.motionScale()).near();
    }

    private static AtmosphereNow at(WeatherFrame a, WeatherFrame b, double alpha, double extra) {
        double t = a.tick() + (b.tick() - a.tick()) * alpha + extra;
        return new AtmosphereNow(true, 847, 1, 150, t, 0, 1, 1, false, a, b, alpha, extra,
                AtmosphereNow.Player.CALM, AtmosphereNow.Player.CALM, List.of(), List.of());
    }

    private static WeatherSample sample(AtmosphereNow now, int x, int z) {
        return WeatherSampler.sample(now.frameA(), now.frameB(), x + .5, 65, z + .5, 64,
                now.weatherTick(), null, new WeatherSample(), now.extrapolateTicks());
    }

    private final PlanetMapClimate map = new PlanetMapClimate((n, x, y, z, h) ->
            WeatherSampler.sample(n.frameA(), n.frameB(), x, y, z, h, n.weatherTick(), null, new WeatherSample(), n.extrapolateTicks()));

    private PlanetMapClimate.Wind shown(AtmosphereNow now, int x, int z) {
        var survey = new AtlasSample(x >> 4, z >> 4, 64, 64, 0, 0, "minecraft:plains",
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0).publicView();
        return map.observe(now, SIDE, survey, x, z).wind();
    }

    @Test void rejectsClampedBearingsAndRecoversGustAfterRecentering() {
        var f = field(1, Topology.BOUNDED, .33);
        var w = packet(f, 16, 16);
        var whole = at(f, f, 0, 0);
        var tile = at(w, w, 0, 0);
        for (int[] p : new int[][]{{4607,0}, {-4096,0}, {0,-4096}, {0,4607}, {4607,4607}}) {
            int x = p[0], z = p[1];
            assertTrue(sample(whole, x, z).windX < -10);
            assertTrue(sample(tile, x, z).windX > 4);
            assertEquals(PlanetMapClimate.Wind.NONE, shown(tile, x, z));
            var recentered = packet(f, f.globalColumnOf(x), f.globalRowOf(z));
            assertEquals(PlanetMapClimate.wind(sample(whole, x, z)), shown(at(recentered, recentered, 0, 0), x, z));
        }
        assertFalse(shown(whole, 4607, 4607).gust().isEmpty());
        assertEquals(shown(whole, 3839, 0), shown(tile, 3839, 0));
        assertEquals(PlanetMapClimate.Wind.NONE, shown(tile, 3840, 0));
    }

    @Test void aMovingFrontNeedsBothWindowsAndTheDisplacedSamples() {
        var a = field(1, Topology.BOUNDED, 3);
        var b = field(2, Topology.BOUNDED, 3);
        var left = packet(a, 16, 16);
        var right = packet(b, 16, 16);
        var tile = at(left, right, .5, 0);
        assertTrue(sample(tile, 3839, 0).windX - sample(at(a, b, .5, 0), 3839, 0).windX > 1);
        assertEquals(PlanetMapClimate.Wind.NONE, shown(tile, 3839, 0));
        assertEquals(PlanetMapClimate.Wind.NONE, shown(at(left, right, 1, 100), -3327, 0));
        var shifted = packet(b, 24, 16);
        assertEquals(PlanetMapClimate.Wind.NONE, shown(at(left, shifted, .5, 0), 4607, 0));
        assertEquals(PlanetMapClimate.wind(sample(at(a, b, 1, 0), 4607, 0)), shown(at(left, shifted, 1, 0), 4607, 0));
        assertEquals(PlanetMapClimate.Wind.NONE, shown(at(left, shifted, 1, 5), 4607, 0));
    }

    @Test void steadyCursorDoesNotBlinkAsTheInterpolationFractionCycles() {
        var a = packet(field(1, Topology.BOUNDED, .33), 16, 16);
        var b = packet(field(2, Topology.BOUNDED, .33), 16, 16);
        for (double fraction : new double[]{0, .25, .5, .75, 1}) {
            var tile = at(a, b, fraction, 0);
            assertEquals("Wind 4 m/s to E", shown(tile, 3763, 0).direction());
            assertEquals(PlanetMapClimate.Wind.NONE, shown(tile, 3764, 0));
        }
    }

    @Test void trueBordersAndWrappedCornersKeepTheirRealWindAndGust() {
        for (var topology : List.of(Topology.BOUNDED, Topology.WRAPPED)) {
            var a = field(1, topology, .33);
            var b = field(2, topology, .33);
            for (int x : new int[]{-8192, 8191}) for (int z : new int[]{-8192, 8191}) {
                int cx = x < 0 && topology == Topology.BOUNDED ? 0 : 31;
                int cz = z < 0 && topology == Topology.BOUNDED ? 0 : 31;
                var w = at(packet(a, cx, cz), packet(b, cx, cz), .5, 0);
                var expected = PlanetMapClimate.wind(sample(at(a, b, .5, 0), x, z));
                assertFalse(expected.gust().isEmpty());
                assertEquals(expected, shown(w, x, z));
            }
        }
    }
}
