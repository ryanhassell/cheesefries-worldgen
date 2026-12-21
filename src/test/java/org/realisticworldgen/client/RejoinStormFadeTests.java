package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereService.Health;
import org.realisticworldgen.fabric.AtmosphereWeatherAdapter;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.atmosphere.AtmosDiagnostics;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.AtmosphereTimeline;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;
import org.realisticworldgen.planet.atmosphere.WindowCodec;
import org.realisticworldgen.planet.atmosphere.WindowSchedule;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class RejoinStormFadeTests {
    private static WeatherFrame storm(boolean warm, int step) {
        var grid = new AtmosGrid(1, 32, 512, 4, 16384, PlanetConfig.Topology.BOUNDED);
        var state = new AtmosState(step, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        Arrays.fill(state.ts, warm ? 15 : -9);
        Arrays.fill(state.ta, warm ? 4 : -10);
        Arrays.fill(d.tDay, warm ? 15 : -9);
        Arrays.fill(d.rainFrac, warm ? 1 : 0);
        Arrays.fill(d.precip, .014f);
        Arrays.fill(d.cloudLow, .8f);
        Arrays.fill(d.hMeanY, 63);
        Arrays.fill(d.windX, 3);
        return FrameQuantizer.build(state, d, grid, 847, .25f, .5f, 0);
    }

    @Test void returningToAHeldStormFadesRainAndSnowOnce() {
        var timeline = new AtmosphereTimeline();
        var health = new AtmosphereHealthFade();
        var camera = new CameraRain();
        var probe = new AtmosphereTimeline.Probe(8, 64, 8, 63);
        for (boolean warm : new boolean[]{true, false}) {
            var end = storm(warm, 502);
            var full = WeatherSampler.sample(end, end, 8, 64, 8, 63, 50200, null);
            assertTrue((warm ? full.rainIntensity : full.sleet) > .4);
            for (var code : new Health[]{Health.PAUSED_UNTIL_RESTART, Health.FAILED, Health.PAUSED, Health.RUNNING}) {
                timeline.forget();
                camera.clear();
                health.reset();
                var join = new WindowCodec.Clock(50000, 50000, 1);
                for (int i = 500; i <= 502; i++) {
                    var near = WeatherFrame.packetWindow(storm(warm, i), 16, 16);
                    health.acceptWindow(timeline, 50000, WindowCodec.decode(WindowCodec.encode(near, null, join)));
                }
                for (int elapsed = 0; elapsed <= 1000; elapsed++) {
                    long game = 50000 + elapsed;
                    int age = code == Health.RUNNING ? 0 : 200 + elapsed;
                    if (WindowSchedule.pointDue(game, 0)) {
                        var point = new WindowCodec.Point(847, code.code, age, new WindowCodec.Clock(game, game, 1),
                                false, 1, .5f, 0, 1, false, 0, 0, 0, 8, 8);
                        health.observe(game);
                        health.acceptPoint(timeline, game, WindowCodec.decodePoint(WindowCodec.encodePoint(point)));
                    }
                    double f = health.factor(game);
                    var raw = timeline.advance(game, probe, probe);
                    double p = health.remainingPrecipitation(f, raw.staleFactor());
                    var view = AtmosphereHealthFade.apply(raw, f, p);
                    var site = timeline.sampleAt(8, 64, 8, 63, 0, null);
                    AtmosphereHealthFade.scale(site, f, p);
                    camera.update(view, timeline, timeline, 8, 64, 8, CameraRain.covered(view, 8, 8));
                    if (elapsed < 400) continue; // join ramp and camera corrections settled
                    double fade = AtmosphereWeatherAdapter.staleFade(age);
                    var server = AtmosphereWeatherAdapter.natural(full, fade, code);
                    assertEquals(server.rain(), view.camera().rain(), 1e-6);
                    assertEquals(server.snow(), view.feet().snow(), 1e-6);
                    assertEquals(server.rain(), site.rainIntensity, 1e-6);
                    assertEquals(server.snow(), site.snowIntensity, 1e-6);
                    assertEquals(server.windX(), site.windX, 1e-6);
                    assertEquals(fade, view.introRamp() * view.staleFactor(), 1e-9);
                    assertEquals(full.sleet * fade, site.sleet, 1e-6);
                    assertEquals(full.rainMmPerTick * fade, view.feet().rainMm(), 1e-7);
                    assertEquals(full.snowMmPerTick * fade, site.snowMmPerTick, 1e-7);
                    if (server.rain() > .15) assertTrue(camera.visible(timeline));
                    if (fade == 0) assertFalse(camera.visible(timeline));
                }
            }
        }
    }

    @Test void aClockCorrectionCanOnlyAttenuateAndFogStillFades() {
        var h = new AtmosphereHealthFade();
        var packet = new WindowCodec.Point(847, Health.PAUSED_UNTIL_RESTART.code, 200,
                new WindowCodec.Clock(100, 50000, 1), false, 1, .5f, 0, 1, false, 0, 0, 0, 8, 8);
        h.acceptPoint(new AtmosphereTimeline(), 100, packet);
        assertEquals(.5, h.factor(500));
        h.observe(120);
        double f = h.factor(120);
        assertEquals(.5, f);
        assertEquals(0, h.remainingPrecipitation(f, 0));
        assertEquals(1, h.remainingPrecipitation(f, .2));
        assertEquals(.5, h.remainingPrecipitation(f, 1));
        var s = new WeatherSample();
        s.rainIntensity = .4f;
        s.fogDensity = .6f;
        double clear = 1 / WeatherSampler.CLEAR_VISIBILITY;
        s.visibilityBlocks = (float) (1 / (clear + .4 / 220 + .03));
        AtmosphereHealthFade.scale(s, f, h.remainingPrecipitation(f, .8));
        assertEquals(.25f, s.rainIntensity);
        assertEquals(.3f, s.fogDensity);
        assertEquals(clear + .25 / 220 + .015, 1.0 / s.visibilityBlocks, 1e-8);
    }

    @Test void independentSilenceStillFadesAllPrecipitationIncludingSleet() {
        var h = new AtmosphereHealthFade();
        var s = new WeatherSample();
        s.snowIntensity = s.sleet = .6f;
        AtmosphereHealthFade.scale(s, .25, h.remainingPrecipitation(.25, .5));
        assertEquals(.15f, s.snowIntensity);
        assertEquals(s.snowIntensity, s.sleet);
    }
}
