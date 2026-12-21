package org.realisticworldgen.client;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.atmosphere.*;

import static org.junit.jupiter.api.Assertions.*;

class PlanetMapWindTests {
    private static final int SIDE = 16384;

    static AtlasSample survey(int x) {
        return new AtlasSample(x >> 4, 0, 64, 64, 0, 0, "minecraft:plains",
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0).publicView();
    }

    static WeatherFrame frame(int step, int health) {
        var grid = new AtmosGrid(1, 32, 512, 1, SIDE, Topology.BOUNDED);
        var state = new AtmosState(step, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        Arrays.fill(d.hMeanY, 64);
        Arrays.fill(state.ts, 12);
        Arrays.fill(d.tDay, 12);
        Arrays.fill(d.precip, .01f);
        Arrays.fill(d.rainFrac, 1);
        Arrays.fill(d.windX, 14.4f);
        Arrays.fill(d.windZ, -10.8f);
        return WeatherFrame.packetWindow(FrameQuantizer.build(state, d, grid, 847, 0, 0, health), 16, 16);
    }

    static AtmosphereTimeline timeline(AtmosphereTimeline t) {
        var clock = new WindowCodec.Clock(0, 0, 1);
        for (int step = 0; step <= 3; step++)
            t.offerWindow(0, WindowCodec.decode(WindowCodec.encode(frame(step, 0), null, clock)));
        var point = new WindowCodec.Point(847, 0, 0, clock, true, .5f, .5f, 0, 1, false, 0, 0, 0, 0, 0);
        t.offerPoint(0, WindowCodec.decodePoint(WindowCodec.encodePoint(point)));
        var camera = new AtmosphereTimeline.Probe(.5, 65, .5, 64);
        for (int tick = 0; tick <= 250; tick++) t.advance(tick, camera, camera);
        return t;
    }

    @Test void aSingleTimelineReadSharesLocalSurfaceWindTemperatureAndPrecipitation() {
        var t = timeline(new AtmosphereTimeline());
        int[] calls = {0};
        var display = new PlanetMapClimate((now, x, y, z, ground) -> {
            calls[0]++;
            assertEquals(65, y);
            assertEquals(64, ground);
            return t.sampleAt(x, y, z, ground, 0, null);
        });
        var near = display.observe(t.now(), SIDE, survey(0), 0, 0);
        assertEquals("Wind 9 m/s to NE", near.wind().direction());
        assertEquals("Air 12\u00b0C", near.local());
        assertEquals("Rain", near.phase());
        assertSame(near, display.observe(t.now(), SIDE, survey(0), 0, 0));
        assertEquals(1, calls[0]);
        var far = display.observe(t.now(), SIDE, survey(512), 512, 0);
        assertEquals("Wind 18 m/s to NE", far.wind().direction());
        assertEquals(2, calls[0]);
    }

    @Test void aMissingLiveSampleCannotFallBackToAnUncorrectedWind() {
        var display = new PlanetMapClimate((now, x, y, z, ground) -> null);
        var ok = sample(frame(1, 0), 847, false, 1, 1, 0);
        assertEquals("", display.observe(ok, SIDE, survey(0), 0, 0).wind().speed());
    }

    @Test void reportWhereWindBlowsEvenAcrossTheNorthBoundary() {
        var s = new WeatherSample();
        String[] bearings = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
        for (int i = 0; i < bearings.length; i++) {
            s.windX = (float) (12 * Math.sin(i * Math.PI / 4));
            s.windZ = (float) (-12 * Math.cos(i * Math.PI / 4));
            assertEquals("Wind 12 m/s to " + bearings[i], PlanetMapClimate.wind(s).direction());
        }
        s.windX = -.01f;
        s.windZ = -.36f;
        assertEquals("Wind 0.4 m/s to N", PlanetMapClimate.wind(s).direction());
        s.windZ = -.2f;
        assertEquals("Wind calm", PlanetMapClimate.wind(s).fit(100, String::length));
        s.windX = Float.NaN;
        assertEquals("", PlanetMapClimate.wind(s).fit(100, String::length));
    }

    @Test void gustIsAnIncrementAndThePanelOnlyUsesWholeLabels() {
        var s = new WeatherSample();
        s.windX = -12;
        s.gust = 2;
        var w = PlanetMapClimate.wind(s);
        assertEquals("Wind to W 12, gust +2 m/s", w.fit(30, String::length));
        assertEquals("Wind 12 m/s to W", w.fit(16, String::length));
        assertEquals("Wind 12 m/s", w.fit(11, String::length));
        assertEquals("", w.fit(10, String::length));
        for (float small : new float[]{0, .99f, Float.NaN, Float.POSITIVE_INFINITY}) {
            s.gust = small;
            assertEquals("Wind 12 m/s to W", PlanetMapClimate.wind(s).fit(100, String::length));
        }
    }

    private static AtmosphereNow sample(WeatherFrame f, long source, boolean held, double ramp, double stale, double jump) {
        return new AtmosphereNow(true, source, 1, f.tick(), f.tick(), jump, ramp, stale, held, f, f, 0, 0,
                AtmosphereNow.Player.CALM, AtmosphereNow.Player.CALM, java.util.List.of(), java.util.List.of());
    }

    @Test void staleHeldOrUnsurveyedLocationsNeverInheritTheLastWind() {
        var display = new PlanetMapClimate();
        var f = frame(1, 0);
        var ok = sample(f, 847, false, 1, 1, 0);
        assertEquals("Wind 18 m/s", display.observe(ok, SIDE, survey(0), 0, 0).wind().speed());
        for (var invalid : new AtmosphereNow[]{AtmosphereNow.EMPTY, sample(f, 847, true, 1, 1, 0),
                sample(f, 848, false, 1, 1, 0), sample(f, 847, false, .7, 1, 0),
                sample(f, 847, false, 1, .9, 0), sample(f, 847, false, 1, 1, .2),
                sample(frame(1, 3), 847, false, 1, 1, 0)})
            assertEquals("", display.observe(invalid, SIDE, survey(0), 0, 0).wind().speed());
        assertEquals("", display.observe(ok, SIDE, null, 0, 0).wind().speed());
        assertEquals("", display.observe(ok, SIDE, survey(16), 0, 0).wind().speed());
        assertEquals("", display.observe(ok, SIDE, survey(6400), 6400, 0).wind().speed());
        assertEquals("", display.observe(ok, SIDE * 2, survey(0), 0, 0).wind().speed());
    }

    @Test void cachedHoverMustRecheckTheLivePairBeforeTheNextPlayerTick() {
        var t = timeline(new AtmosphereTimeline());
        int[] calls = {0};
        var display = new PlanetMapClimate((now, x, y, z, ground) -> {
            calls[0]++;
            return t.sampleAt(x, y, z, ground, 0, null);
        }, t::pair);
        var published = t.now();
        var first = display.observe(published, SIDE, survey(0), 0, 0);
        assertEquals("Wind 9 m/s to NE", first.wind().direction());
        assertSame(first, display.observe(published, SIDE, survey(0), 0, 0));
        assertEquals(1, calls[0]);

        // The window changes on receipt. The last published player sample
        // still belongs to the previous pair until the next client tick.
        var clock = new WindowCodec.Clock(251, 251, 1);
        assertTrue(t.tryOfferWindow(251, WindowCodec.decode(WindowCodec.encode(frame(3, 0), null, clock))));
        assertNotSame(published.frameB(), t.pair().b());
        var stale = display.observe(published, SIDE, survey(0), 0, 0);
        assertEquals("", stale.local());
        assertEquals("", stale.phase());
        assertEquals(PlanetMapClimate.Wind.NONE, stale.wind());
        assertEquals(1, calls[0]);

        var eye = new AtmosphereTimeline.Probe(.5, 65, .5, 64);
        var current = t.advance(251, eye, eye);
        assertEquals(first.wind(), display.observe(current, SIDE, survey(0), 0, 0).wind());
        assertEquals(2, calls[0]);
        t.forget();
        assertEquals(stale, display.observe(current, SIDE, survey(0), 0, 0));
        assertEquals(2, calls[0]);
    }
}
