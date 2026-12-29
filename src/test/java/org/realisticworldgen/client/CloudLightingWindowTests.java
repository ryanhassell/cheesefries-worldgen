package org.realisticworldgen.client;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.atmosphere.AtmosDiagnostics;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.AtmosphereNow;
import org.realisticworldgen.planet.atmosphere.AtmosphereTimeline;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.WindowCodec;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CloudLightingWindowTests {
    private static WeatherFrame frame(Topology topology) {
        var grid = AtmosGrid.of(new PlanetConfig(16384, 128, 32, .70, 1, .45, 63, topology, true));
        return FrameQuantizer.build(new AtmosState(0, 1, grid.count()), new AtmosDiagnostics(grid.count()),
                grid, 1, .25f, .5f, 0);
    }

    private static void publish(WeatherFrame a, WeatherFrame b, double alpha, float darkness) {
        // A dry overcast still affects cloud lighting independently of liquid display.
        var camera = new AtmosphereNow.Player(0, 0, 0, 0, 0, darkness, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        AtmosphereView.publishForTest(new AtmosphereNow(true, a.sourceId(), 1, 1, 1, 0, 1, 1, false,
                a, b, alpha, 0, camera, camera, List.of(), List.of()));
    }

    @AfterEach void clear() { AtmosphereView.forget(); }

    @Test void disabledSessionStopsReportingTheLastStormBeforeReconnect() throws Exception {
        var field = AtmosphereSky.class.getDeclaredField("SMOOTHER");
        field.setAccessible(true);
        var sky = (AtmosphereSkyMapping.Smoother) field.get(null);
        var running = AtmosphereSky.class.getDeclaredField("running");
        running.setAccessible(true);
        try {
            PlanetClient.clearWeatherSession();
            running.setBoolean(null, true);
            var storm = new AtmosphereSkyMapping.Input(true, .95, 1, true, 80, 1, 0, 0, 64, 256);
            for (int i = 0; i < 60; i++) sky.step(storm);
            // Briefly missing data still fades with the normal slew.
            sky.step(AtmosphereSkyMapping.Input.clear(256));
            assertEquals(1 - AtmosphereSkyMapping.SLEW, AtmosphereSky.rainLevel(), 1e-6);
            assertTrue(AtmosphereSky.thunderLevel() > 0);
            assertTrue(AtmosphereSky.cloudShare() > 0);

            var failure = new IllegalStateException("test only");
            ClientAtmosphereGuard.run("AtmosphereView.tick", () -> { throw failure; });
            ClientAtmosphereGuard.run("AtmosphereSky.tick", sky::reset);
            assertSame(failure, ClientAtmosphereGuard.firstFailure());
            assertTrue(sky.rain() > 0, "the disabled tick never clears the smoother");
            assertAll(() -> assertEquals(0, AtmosphereSky.rainLevel()),
                    () -> assertEquals(0, AtmosphereSky.thunderLevel()),
                    () -> assertEquals(0, AtmosphereSky.cloudShare()));
        } finally {
            PlanetClient.clearWeatherSession();
        }
    }

    @Test void joinAfterSkippedDisconnectRetiresOldSkyAndGuardButKeepsNewWindow() throws Exception {
        var field = AtmosphereSky.class.getDeclaredField("SMOOTHER");
        field.setAccessible(true);
        var sky = (AtmosphereSkyMapping.Smoother) field.get(null);
        try {
            AtmosphereView.levelChanged(new Object());
            sky.step(new AtmosphereSkyMapping.Input(true, .95, 1, true, 80, 1, 0, 0, 64, 256));
            assertTrue(AtmosphereSky.rainLevel() > 0);
            assertTrue(AtmosphereSky.thunderLevel() > 0);
            ClientAtmosphereGuard.trip("old session", new IllegalStateException("test only"));

            AtmosphereView.levelChanged(new Object());
            assertTrue(ClientAtmosphereGuard.disabled(), "a portal alone must not restart failed weather");
            var fresh = WeatherFrame.packetWindow(frame(Topology.BOUNDED), 16, 16);
            publish(fresh, fresh, 0, .2f);
            assertFalse(AtmosphereView.ready());

            PlanetClient.clearWeatherSession();
            assertEquals(0, AtmosphereSky.rainLevel());
            assertEquals(0, AtmosphereSky.thunderLevel());
            assertEquals(0, ClientAtmosphereGuard.trips());
            assertNull(ClientAtmosphereGuard.firstFailure());
            assertTrue(AtmosphereView.ready());
            assertSame(fresh, AtmosphereView.player().frameA());
        } finally {
            PlanetClient.clearWeatherSession();
        }
    }

    @Test void ticklessPortalClearsDisplayedStormEvenWithoutWeatherCompanion() throws Exception {
        var field = AtmosphereSky.class.getDeclaredField("SMOOTHER");
        field.setAccessible(true);
        var sky = (AtmosphereSkyMapping.Smoother) field.get(null);
        Object home = new Object(), nether = new Object(), back = new Object();
        try {
            AtmosphereView.levelChanged(home);
            var storm = new AtmosphereSkyMapping.Input(true, .95, 1, true, 80, 1, 0, 0, 64, 256);
            for (int i = 0; i < 60; i++) sky.step(storm);
            AtmosphereView.levelChanged(home);
            assertEquals(1, AtmosphereSky.rainLevel());
            assertEquals(1, AtmosphereSky.thunderLevel());

            AtmosphereView.levelChanged(nether);
            AtmosphereView.levelChanged(back);
            assertFalse(AtmosphereView.ready());
            assertFalse(AtmosphereSky.raining());
            assertEquals(0, AtmosphereSky.rainLevel());
            assertEquals(0, AtmosphereSky.thunderLevel());

            sky.step(storm);
            AtmosphereView.levelChanged(back);
            assertEquals(AtmosphereSkyMapping.SLEW, AtmosphereSky.rainLevel(), 1e-6);
        } finally {
            AtmosphereSky.forget();
        }
    }

    @Test void portalRoundTripWithoutATickRetiresBothLightingAndHeldWindows() throws Exception {
        var field = AtmosphereView.class.getDeclaredField("TIMELINE");
        field.setAccessible(true);
        var timeline = (AtmosphereTimeline) field.get(null);
        var grid = frame(Topology.BOUNDED);
        var old = WeatherFrame.packetWindow(grid, 16, 16);
        var fresh = WeatherFrame.packetWindow(grid, 17, 16);
        var clock = new WindowCodec.Clock(1200, old.tick(), 1);
        Object start = new Object(), nether = new Object(), back = new Object();
        AtmosphereView.levelChanged(start);
        timeline.offerFrame(1200, old, null);
        timeline.offerClock(clock);
        publish(old, old, 0, .95f);
        assertSame(old, AtmosphereView.newest());
        assertEquals(.95f, AtmosphereFacade.skyDarkness());

        AtmosphereView.levelChanged(nether);
        assertNull(AtmosphereView.newest());
        AtmosphereView.levelChanged(back);
        assertFalse(AtmosphereView.ready());
        assertNull(AtmosphereView.newest());
        assertEquals(0, AtmosphereFacade.skyDarkness());

        // Same source and weather tick, but the replacement level owns this window.
        timeline.offerFrame(1200, fresh, null);
        timeline.offerClock(clock);
        publish(fresh, fresh, 0, .2f);
        AtmosphereView.levelChanged(back);
        assertSame(fresh, AtmosphereView.newest());
        assertEquals(.2f, AtmosphereFacade.skyDarkness());
    }

    @Test void aWetEdgeCannotStartSkyRainBeforeTheDestinationWindowArrives() {
        var grid = AtmosGrid.of(new PlanetConfig(16384, 128, 32, .70, 1, .45, 63, Topology.BOUNDED, true));
        var start = new AtmosphereTimeline.Probe(8, 65, 8, 63);
        var end = new AtmosphereTimeline.Probe(6152, 65, 8, 63);
        for (boolean snow : new boolean[]{false, true}) {
            var timeline = new AtmosphereTimeline();
            var full = new WeatherFrame[5];
            for (int step = 0; step < full.length; step++) {
                var state = new AtmosState(step, 100, grid.count());
                var d = new AtmosDiagnostics(grid.count());
                for (int i = 0; i < grid.count(); i++) {
                    d.tDay[i] = state.ts[i] = snow ? -7 : 17;
                    state.ta[i] = state.ts[i] - 8;
                    d.rainFrac[i] = snow ? 0 : 1;
                    d.hMeanY[i] = 63;
                    if (grid.x(i) >= 14 && grid.x(i) <= 24) {
                        state.c[i] = 1;
                        d.cloudLow[i] = .97f;
                        d.precip[i] = .045f;
                    }
                }
                full[step] = FrameQuantizer.build(state, d, grid, 847, .25f, .5f, 0);
            }
            for (int t = 0; t <= 200; t++) {
                if (t % 100 == 0) {
                    var clock = new WindowCodec.Clock(t, t, 1);
                    for (int step = t == 0 ? 0 : t / 100 + 2; step <= t / 100 + 2; step++) {
                        var near = WeatherFrame.packetWindow(full[step], 16, 16);
                        timeline.offerWindow(t, WindowCodec.decode(WindowCodec.encode(near, null, clock)));
                    }
                }
                AtmosphereView.publishForTest(timeline.advance(t, start, start), start.x(), start.y(), start.z());
            }
            assertTrue(AtmosphereSky.raining(), "covered storm");
            for (int t = 201; t < 207; t++) {
                var outside = timeline.advance(t, end, end);
                AtmosphereView.publishForTest(outside, end.x(), end.y(), end.z());
                assertTrue((snow ? outside.camera().snow() : outside.camera().rain()) > .15f);
                assertFalse(CameraRain.covered(outside, end.x(), end.z()));
                assertEquals(0, AtmosphereFacade.cloudDarkness(end.x(), end.z()));
                assertFalse(AtmosphereSky.raining(), "old window cannot supply the destination sky");
                assertSame(outside, AtmosphereView.player(), "keep the frame for other sites");
            }
            for (int step = 2; step < full.length; step++) {
                var near = WeatherFrame.packetWindow(full[step], 28, 16);
                timeline.offerWindow(207, WindowCodec.decode(WindowCodec.encode(near, null, new WindowCodec.Clock(207, 207, 1))));
            }
            var local = timeline.advance(207, end, end);
            AtmosphereView.publishForTest(local, end.x(), end.y(), end.z());
            assertTrue(CameraRain.covered(local, end.x(), end.z()));
            assertFalse(AtmosphereSky.raining());
            AtmosphereView.forget();
        }
    }

    @Test void onlyContributingWindowsMayDarkenTheCloudFrame() {
        var grid = frame(Topology.BOUNDED);
        var west = WeatherFrame.packetWindow(grid, 16, 16);
        var east = WeatherFrame.packetWindow(grid, 17, 16);
        double edge = west.blockX(west.originX()) + (west.cellsX() - .5) * west.cellWidth();
        publish(west, east, 0, .95f);
        assertEquals(.95f, AtmosphereFacade.cloudDarkness(edge - .125, 0));
        assertEquals(0, AtmosphereFacade.cloudDarkness(edge, 0));
        assertEquals(.95f, AtmosphereFacade.skyDarkness());
        publish(west, east, .5, .95f);
        assertEquals(.95f, AtmosphereFacade.cloudDarkness(edge - .125, 0));
        assertEquals(0, AtmosphereFacade.cloudDarkness(edge + .125, 0));
        publish(west, east, 1, .42f);
        assertEquals(.42f, AtmosphereFacade.cloudDarkness(edge + .125, 0));
        assertEquals(0, AtmosphereFacade.rain());
        AtmosphereView.forget();
        assertEquals(0, AtmosphereFacade.cloudDarkness(.125, 0));
    }

    @Test void wrappedOvercastKeepsItsLightAndAnUncoveredColumnIsClear() {
        var west = WeatherFrame.packetWindow(frame(Topology.WRAPPED), 0, 16);
        double half = west.globalCellsX() * west.cellWidth() / 2;
        publish(west, west, .5, .72f);
        for (double x : new double[]{-half, half, 3 * half}) {
            assertEquals(.72f, AtmosphereFacade.cloudDarkness(x, 0));
        }
        assertEquals(0, AtmosphereFacade.cloudDarkness(.125, 0));
        assertEquals(.72f, AtmosphereFacade.skyDarkness());
    }
}
