package org.realisticworldgen.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.atmosphere.AtmosDiagnostics;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.AtmosphereNow;
import org.realisticworldgen.planet.atmosphere.AtmosphereTimeline;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;
import org.realisticworldgen.planet.atmosphere.WindowCodec;

import java.util.Arrays;
import java.util.List;

import static net.minecraft.world.level.biome.Biome.Precipitation.*;
import static org.junit.jupiter.api.Assertions.*;

class CameraRainTests {
    private static final class Site implements PrecipitationPass.Reads {
        AtmospherePrecipitation.Forms forms = new AtmospherePrecipitation.Forms(0, 0, 1, 200, 63, 200);
        public AtmospherePrecipitation.Forms forms(ClientLevel level) { return forms; }
        public boolean loaded(ClientLevel level, BlockPos pos) { return true; }
        public boolean impact(ClientLevel level, BlockPos pos) { return true; }
    }
    private final Site site = new Site();
    private final PrecipitationPass columns = new PrecipitationPass(site);
    private final PrecipitationPass splashes = new PrecipitationPass(site);

    @BeforeEach void setup() {
        AtmosphereFacade.forceForTest(true);
        AtmosphereView.publishForTest(AtmosphereNow.EMPTY);
    }
    @AfterEach void cleanup() {
        AtmosphereView.publishForTest(AtmosphereNow.EMPTY);
        AtmosphereFacade.forceForTest(null);
    }

    private static AtmosphereNow state(long tick, float rain, float snow, int hazard) {
        var point = new AtmosphereNow.Player(rain, snow, hazard == 1 ? .1f : 0, 0, 0, 0, 0, 0, 0, 0,
                hazard == 2 ? .001f : 0, hazard == 3 ? .001f : 0, 0, 0, 0, 0, 0);
        return new AtmosphereNow(true, 1, 1, tick, tick, 0, 1, 1, false, null, null, 0, 0,
                point, point, List.of(), List.of());
    }

    @Test void liquidPassesReadTheSameDecisionWithoutChangingTheCameraOrTheBlockPhase() {
        float[] raw = {.12f, .16f, .12f, .09f, .12f};
        boolean[] visible = {false, true, true, false, false};
        for (int i = 0; i < raw.length; i++) {
            var now = state(i, raw[i], 0, 0);
            AtmosphereView.publishForTest(now);
            float shown = AtmosphereFacade.rain(now);
            assertEquals((raw[i] - .05) / .95, shown, 1e-7);
            for (float partial : new float[]{0, .25f, .99f}) {
                float displayed = visible[i] ? shown : 0;
                float rain = columns.columns(null, partial);
                if (partial == 0) System.out.printf("tick=%d raw=%.3f shown=%.6f columns=%.6f%n", i, raw[i], shown, rain);
                assertEquals(displayed, rain);
                assertEquals(displayed, splashes.splashes(null, partial));
                assertEquals(visible[i] ? RAIN : NONE, columns.at(null, BlockPos.ZERO));
                assertEquals(visible[i] ? RAIN : NONE, splashes.at(null, BlockPos.ZERO));
            }
            assertSame(now, AtmosphereView.player());
            assertEquals(RAIN, AtmosphereFacade.precipitation(now));
            assertEquals(shown, AtmosphereFacade.skyRain(now));
        }
    }

    @Test void lightningFreezingRainAndSmallHailProtectExistingTraceLevelsImmediately() {
        int tick = 0;
        for (int hazard = 1; hazard <= 3; hazard++) {
            for (float rain : new float[]{.08f, .12f, Math.nextDown(.05f)}) {
                var now = state(tick++, rain, 0, rain == .12f ? 0 : hazard);
                AtmosphereView.publishForTest(now);
                assertEquals(AtmosphereFacade.rain(now), columns.columns(null, 0));
                assertEquals(AtmosphereFacade.rain(now), splashes.splashes(null, 0));
            }
        }
    }

    @Test void ordinaryStreaksCannotStartOnHiddenDrizzle() {
        var now = state(1, .12f, 0, 0);
        AtmosphereView.publishForTest(now);
        var air = new Air.State();
        AtmosphereFacade.apply(air, now);
        assertTrue(air.rain > .04);
        assertEquals(0, new LocalRain().want(air));
        assertEquals(0, LocalRain.streaks(air, site.forms));
        assertEquals(0, AfterRain.landingRain(air));
        var virga = new AtmospherePrecipitation.Forms(0, .6, 0, 200, 63, 200);
        assertEquals(14.4, LocalRain.streaks(air, virga), 1e-6);
        now = state(2, .12f, 0, 1);
        AtmosphereView.publishForTest(now);
        AtmosphereFacade.apply(air, now);
        assertEquals(24 * air.rain, LocalRain.streaks(air, site.forms), 1e-6);
        assertEquals(air.rain, AfterRain.landingRain(air));
        air.y = 200;
        assertEquals(0, LocalRain.streaks(air, site.forms));
        air.localWeather = false;
        AtmosphereView.publishForTest(AtmosphereNow.EMPTY);
        assertEquals(air.rain, AfterRain.landingRain(air));
    }

    @Test void lateEndOfFreezingRainCannotPromoteLaterDrizzle() {
        var timeline = new AtmosphereTimeline();
        var grid = AtmosGrid.of(new PlanetConfig(8192, 128, 32, .70, 1, .45, 63, PlanetConfig.Topology.BOUNDED, true));
        var eye = new AtmosphereTimeline.Probe(0, 65, 0, 63);
        var d = new AtmosDiagnostics(grid.count());
        Arrays.fill(d.rainFrac, 1);
        Arrays.fill(d.cloudLow, .5f);
        Arrays.fill(d.hMeanY, 63);
        int drizzle = 0, displayed = 0;
        for (int tick = 0; tick < 3200; tick++) {
            // The next bracket arrives five ticks late. A clear interval
            // separates the initial freezing rain from ordinary drizzle.
            if (tick == 0 || tick % 100 == 5) {
                int step = tick == 0 ? 0 : tick / 100 + 1;
                Arrays.fill(d.freezing, step < 4);
                Arrays.fill(d.precip, step < 4 ? .006f : step < 12 ? 0 : .0014f);
                var frame = FrameQuantizer.build(new AtmosState(step, 100, grid.count()), d, grid, 847, .25f, .5f, 0);
                timeline.offerFrame(tick, frame, null);
                timeline.offerClock(new WindowCodec.Clock(tick, tick, 1));
            }
            var now = timeline.advance(tick, eye, eye);
            AtmosphereView.publishForTest(now);
            if (tick == 250) {
                assertTrue(now.camera().freezingRain() > 0);
                assertTrue(columns.columns(null, 0) > 0);
            }
            if (tick == 1100) assertEquals(0, columns.columns(null, 0));
            if (tick < 1300) continue;
            assertEquals(0, timeline.sampleAt(0, 65, 0, 63, 0, null).freezingRain);
            assertTrue(now.camera().rain() < .10);
            if (now.camera().rain() > .05) drizzle++;
            if (columns.columns(null, 0) > 0 || splashes.splashes(null, 0) > 0) displayed++;
        }
        assertTrue(drizzle > 1800);
        assertEquals(0, displayed);
    }

    @Test void numericalTailsDoNotArmAnyOfTheThreeHazardOverrides() {
        for (int hazard = 1; hazard <= 3; hazard++) {
            for (float trace : new float[]{10 * Float.MIN_VALUE, 1e-9f, .00001f, .001f}) {
                var p = new AtmosphereNow.Player(.08f, 0, hazard == 1 ? trace : 0, 0, 0, 0, 0, 0, 0, 0,
                        hazard == 2 ? trace : 0, hazard == 3 ? trace : 0, 0, 0, 0, 0, 0);
                var n = new AtmosphereNow(true, 1, 1, 10, 10, 0, 1, 1, false, null, null, 0, 0,
                        p, p, List.of(), List.of());
                var gate = new CameraRain();
                gate.update(n, this, this, 0, 65, 0, true);
                assertEquals(trace >= .00001f, gate.visible(this));
                assertEquals(RAIN, AtmosphereFacade.precipitation(n));
            }
        }
    }

    @Test void mixedSnowRetainsItsOwnVisibilityAndHailStillUsesTheFeet() {
        var sample = state(1, .14f, .12f, 0);
        var feet = new AtmosphereNow.Player(.25f, 0, 18, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        var now = new AtmosphereNow(true, 1, 1, 1, 1, 0, 1, 1, false, null, null, 0, 0,
                sample.camera(), feet, List.of(), List.of());
        AtmosphereView.publishForTest(now);
        var air = new Air.State();
        AtmosphereFacade.apply(air, now);
        assertEquals(0, columns.columns(null, 0));
        assertTrue(LocalSnow.visible(air.localWeather, air.snow, false));
        assertTrue(new LocalSnow().want(air) > 0, "snow does not require visible liquid");
        assertEquals(18, LocalHail.shower(air).diameterMm());
        assertEquals(RAIN, AtmosphereFacade.precipitation(now));
        assertSame(feet, AtmosphereView.player().feet());
    }

    @Test void doubleCutoffsClampAndHealthFalloffApplyExactlyOnce() {
        int t = 0;
        for (float intensity : new float[]{Math.nextDown(.15f), .15f, .10f, Math.nextDown(.10f),
                Math.nextDown(.05f), .05f, 1.1f, Float.NaN, .12f, Float.POSITIVE_INFINITY, -1}) {
            boolean hazard = intensity <= .05f;
            var now = state(t, intensity, 0, hazard ? 2 : 0);
            AtmosphereView.publishForTest(now);
            boolean shown = t == 1 || t == 2 || t == 5 || t == 6;
            float output = columns.columns(null, 0);
            assertEquals(shown, output > 0, "tick " + t);
            assertTrue(output >= 0 && output <= 1);
            if (t == 6) assertEquals(1, output);
            t++;
        }
        double[] fades = {1, .5, .12, .09, 0, .12};
        for (int i = 0; i < fades.length; i++) {
            var now = AtmosphereHealthFade.apply(state(t++, 1, 0, 0), fades[i]);
            AtmosphereView.publishForTest(now);
            assertEquals(i < 3 ? AtmosphereFacade.rain(now) : 0, columns.columns(null, 0));
        }
    }

    @Test void hollowSplashesNeedCurrentRainEvenWhileTheSkyExtrapolates() {
        var grid = new AtmosGrid(1, 8, 512, 8, 4096, PlanetConfig.Topology.BOUNDED);
        var timeline = new AtmosphereTimeline();
        var eye = new AtmosphereTimeline.Probe(8, 97, 8, 96);
        var air = new Air.State();
        air.x = eye.x(); air.y = eye.y(); air.z = eye.z();
        for (int step = 0; step <= 3; step++) {
            var state = new AtmosState(step, 100, grid.count());
            var d = new AtmosDiagnostics(grid.count());
            Arrays.fill(state.ts, 18);
            Arrays.fill(state.ta, 4);
            Arrays.fill(d.tDay, 18);
            Arrays.fill(d.hMeanY, 96);
            Arrays.fill(d.rainFrac, 1);
            Arrays.fill(d.precip, .044f);
            var frame = FrameQuantizer.build(state, d, grid, 847, 0, .5f, 0);
            int arrival = step == 3 ? 203 : 0;
            timeline.offerFrame(arrival, frame, null);
            timeline.offerClock(new WindowCodec.Clock(arrival, arrival, 1));
            if (step < 2) continue;
            if (step == 2) timeline.advance(0, eye, eye);
            for (int tick = step == 2 ? 199 : 203; tick <= (step == 2 ? 202 : 204); tick++) {
                var now = timeline.advance(tick, eye, eye);
                AtmosphereView.publishForTest(now, air.x, air.y, air.z);
                AtmosphereFacade.apply(air, now);
                assertFalse(now.holding());
                assertTrue(now.camera().rain() > .8);
                double landing = AfterRain.landingRain(air);
                assertTrue(landing > 0, "ordinary rain continues");
                assertEquals(tick <= 200 || tick >= 203, AfterRain.poolRain(air, landing), "tick " + tick);
            }
        }
    }

    @Test void disconnectClearsAnActiveShowerBeforeTheNextWorldPublishes() {
        AtmosphereView.publishForTest(state(5, 1, 0, 0));
        assertEquals(1, columns.columns(null, 0));
        AtmosphereView.forget();
        assertFalse(AtmosphereView.rainVisible(null));
        AtmosphereView.publishForTest(state(6, .12f, 0, 0));
        assertEquals(0, columns.columns(null, 0));
        assertEquals(0, splashes.splashes(null, 0));
    }

    private static AtmosphereNow sample(long source, long generation, long game, double weather, float rain,
                                        double stale, WeatherFrame a, WeatherFrame b, double alpha) {
        var p = state(game, rain, 0, 0).camera();
        return new AtmosphereNow(true, source, generation, game, weather, 0, 1, stale, false, a, b, alpha, 0,
                p, p, List.of(), List.of());
    }

    @Test void lifecycleAndDiscontinuousMovesClearOnlyTheLocalHistory() {
        var gate = new CameraRain();
        Object world = new Object(), viewer = new Object();
        for (String event : List.of("world", "player", "source", "game", "clock", "lateral", "vertical",
                "coverage", "invalid", "stale", "forget", "missing", "generation", "continuous")) {
            gate.clear();
            gate.update(state(4, .2f, 0, 0), world, viewer, 0, 64, 0, true);
            assertTrue(gate.visible(world));
            gate.update(state(4, .01f, 0, 0), world, viewer, 0, 64, 0, true);
            assertTrue(gate.visible(world), "duplicate frame must not advance the bit");
            Object next = event.equals("world") ? new Object() : world;
            if (event.equals("forget")) gate.clear();
            if (event.equals("missing")) gate.update(AtmosphereNow.EMPTY, world, viewer, 0, 64, 0, false);
            var n = sample(event.equals("source") ? 2 : 1, event.equals("generation") ? 2 : 1,
                    event.equals("game") ? 3 : 5, event.equals("clock") ? 3 : 5, .12f,
                    event.equals("stale") ? 0 : 1, null, null, 0);
            gate.update(n, next, event.equals("player") ? new Object() : viewer,
                    event.equals("lateral") ? 32 : 1, event.equals("vertical") ? 128 : 64,
                    event.equals("invalid") ? Double.NaN : 0, !event.equals("coverage"));
            assertEquals(event.equals("generation") || event.equals("continuous"), gate.visible(next), event);
            assertFalse(gate.visible(new Object()));
        }
    }

    private static WeatherFrame frame(PlanetConfig.Topology topology) {
        var grid = AtmosGrid.of(new PlanetConfig(16384, 128, 32, .70, 1, .45, 63, topology, true));
        return FrameQuantizer.build(new AtmosState(0, 1, grid.count()), new AtmosDiagnostics(grid.count()),
                grid, 1, .25f, .5f, 0);
    }

    private static void publishShower(Air.State air, WeatherFrame window, long tick) {
        var p = new AtmosphereNow.Player(.525f, .525f, 18, 0, 0, .9f, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        var now = new AtmosphereNow(true, window.sourceId(), 1, tick, tick, 0, 1, 1, false,
                window, window, 0, 0, p, p, List.of(), List.of());
        AtmosphereView.publishForTest(now, air.x, air.y, air.z);
        AtmosphereFacade.apply(air, now);
    }

    private static void assertShower(Air.State air, boolean here) {
        var virga = new AtmospherePrecipitation.Forms(0, .6, 0, 260, 63, 260);
        assertAll(
                () -> assertEquals(here ? 10 : 0, new LocalSnow().want(air), 1e-5, "flakes"),
                () -> assertEquals(here ? 12 : 0, new LocalRain().want(air), 1e-5, "streaks"),
                () -> assertEquals(here ? 14.4 : 0, LocalRain.streaks(air, virga), 1e-5, "virga"),
                () -> assertEquals(here ? 8.4 : 0, new LocalHail().want(air), 1e-5, "pellets"),
                () -> assertEquals(here, LocalHail.shower(air) != null, "hail impact audio"));
    }

    @Test void newLocalParticlesAndHailImpactsWaitForTheDestinationSample() {
        var grid = frame(PlanetConfig.Topology.BOUNDED);
        var west = WeatherFrame.packetWindow(grid, 16, 16);
        var air = new Air.State();
        air.y = 64;
        publishShower(air, west, 1);
        assertShower(air, true);
        // The air tick runs before the camera tick, even inside a covered window.
        air.x = 256;
        assertTrue(CameraRain.covered(AtmosphereView.player(), air.x, air.z));
        assertShower(air, false);
        air.x = 0;
        air.y += 128;
        assertShower(air, false);
        publishShower(air, west, 2);
        assertShower(air, true);

        // The clamped sample is still wet. Lighting and local effects must agree until recentered.
        air.x = west.blockX(west.originX()) + (west.cellsX() - .5) * west.cellWidth();
        publishShower(air, west, 3);
        assertTrue(air.snow > .4 && AtmosphereView.ready());
        assertEquals(0, AtmosphereFacade.cloudDarkness(air.x, air.z));
        assertShower(air, false);
        publishShower(air, WeatherFrame.packetWindow(grid, 17, 16), 4);
        assertEquals(.9f, AtmosphereFacade.cloudDarkness(air.x, air.z));
        assertShower(air, true);
    }

    @Test void twoBlocksPastThePacketEdgeStopTheShowerBeforeTheCameraTick() {
        var west = WeatherFrame.packetWindow(frame(PlanetConfig.Topology.BOUNDED), 16, 16);
        double right = west.blockX(west.originX()) + (west.cellsX() - .5) * west.cellWidth();
        var air = new Air.State();
        air.y = 64;
        air.x = right - 1;
        publishShower(air, west, 1);
        assertShower(air, true);
        air.x = right + 1;
        assertTrue(AtmosphereView.rainVisible(null), "the last camera is still wet");
        assertFalse(CameraRain.covered(AtmosphereView.player(), air.x, air.z));
        assertShower(air, false);
        air.x = right - 1;
        assertShower(air, true); // coverage checks must not consume the published sample
    }

    @Test void twoBlocksAcrossTheWrappedSeamKeepTheShower() {
        var window = WeatherFrame.packetWindow(frame(PlanetConfig.Topology.WRAPPED), 0, 16);
        var air = new Air.State();
        air.x = window.globalCellsX() * window.cellWidth() / 2 - 1;
        air.y = 64;
        publishShower(air, window, 1);
        air.x = -air.x;
        assertShower(air, true);
    }

    @Test void rejectClampedEdgesOfContributingFramesAndKeepWrappedTravel() {
        var bounded = frame(PlanetConfig.Topology.BOUNDED);
        var a = WeatherFrame.packetWindow(bounded, 16, 16);
        var b = WeatherFrame.packetWindow(bounded, 17, 16);
        double left = a.blockX(a.originX()) - a.cellWidth() / 2;
        double right = left + a.cellsX() * a.cellWidth();
        var now = sample(1, 1, 1, 1, .9f, 1, a, b, 0);
        assertTrue(CameraRain.covered(now, left, 0));
        assertFalse(CameraRain.covered(now, Math.nextDown(left), 0));
        assertFalse(CameraRain.covered(now, right, 0));
        assertFalse(CameraRain.covered(now, 0, right));
        assertFalse(CameraRain.covered(sample(1, 1, 1, 1, .9f, 1, a, b, .5), left, 0));
        assertTrue(CameraRain.covered(sample(1, 1, 1, 1, .9f, 1, a, b, 1), right, 0));
        assertFalse(CameraRain.covered(sample(2, 1, 1, 1, .9f, 1, a, b, 1), 0, 0));
        var w = WeatherFrame.packetWindow(frame(PlanetConfig.Topology.WRAPPED), 0, 0);
        double edge = w.globalCellsX() * w.cellWidth() / 2 - 1;
        var gate = new CameraRain();
        for (int i = 0; i < 3; i++) {
            double x = i == 1 ? -edge : edge;
            var n = sample(1, 1, i, i, i == 0 ? .2f : .12f, 1, w, w, 0);
            gate.update(n, this, this, x, 64, x, CameraRain.covered(n, x, x));
            assertTrue(gate.visible(this), "wrapped seam " + i);
        }
    }
}
