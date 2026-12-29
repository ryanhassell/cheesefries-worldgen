package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.LocalWeatherPackets;
import org.realisticworldgen.fabric.RainPuddlePolicy;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.atmosphere.AtmosColumn;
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

import static org.junit.jupiter.api.Assertions.*;

class LightShowerTests {
    @Test void steadyLiquidBelowStormEntryMakesItThroughThePacketWindow() {
        lightWindow(18, 2, .0022f, false);
    }

    @Test void traceSnowCannotBlackOutLiquidDuringAnAboveFreezingMix() {
        lightWindow(.4f, -16, .0034f, true);
    }

    private void lightWindow(float surface, float upper, float rate, boolean mixed) {
        var grid = new AtmosGrid(1, 32, 512, 4, 16384, PlanetConfig.Topology.BOUNDED);
        var timeline = new AtmosphereTimeline();
        var eye = new AtmosphereTimeline.Probe(8, 65, 8, 63);
        var feet = new AtmosphereTimeline.Probe(8, 64, 8, 63);
        var gate = new CameraRain();
        var dry = new CameraRain();
        for (int tick = 0; tick <= 600; tick++) {
            if (tick % 100 == 0) {
                for (int i = tick == 0 ? 0 : tick / 100 + 2; i <= tick / 100 + 2; i++) {
                    var state = new AtmosState(i, 100, grid.count());
                    var d = new AtmosDiagnostics(grid.count());
                    Arrays.fill(state.ts, surface);
                    Arrays.fill(state.ta, upper);
                    Arrays.fill(d.tDay, surface);
                    Arrays.fill(d.rainFrac, (float) AtmosColumn.liquidFraction(upper, surface));
                    Arrays.fill(d.precip, i < 5 ? rate : 0);
                    Arrays.fill(d.cloudLow, .7f);
                    Arrays.fill(d.hMeanY, 63);
                    var frame = FrameQuantizer.build(state, d, grid, 847, .25f, .5f, 0);
                    var near = WeatherFrame.packetWindow(frame, 16, 16);
                    var clock = new WindowCodec.Clock(tick, tick, 1);
                    timeline.offerWindow(tick, WindowCodec.decode(WindowCodec.encode(near, null, clock)));
                }
            }
            var n = timeline.advance(tick, eye, feet);
            boolean covered = CameraRain.covered(n, 8, 8);
            gate.update(n, this, this, 8, 65, 8, covered, .67f);
            dry.update(n, this, this, 8, 65, 8, covered, .12f);
            assertFalse(dry.visible(this));
            assertFalse(RainPuddlePolicy.forms(n.camera().rain(), n.camera().snow(), true, true, true));
            if (tick < 200 || tick >= 500) assertFalse(gate.visible(this));
            if (tick >= 200 && tick <= 400) {
                assertTrue(n.camera().rain() > .10 && n.camera().rain() < .15);
                assertTrue(AtmosphereFacade.rain(n) > .04);
                assertFalse(LocalSnow.visible(true, AtmosphereFacade.snow(n), false));
                assertEquals(mixed, n.camera().snow() > .05f);
                assertEquals(tick >= 200 + LocalWeatherPackets.SEND_TICKS - 1, gate.visible(this));
            }
        }
    }

    private static AtmosphereNow sample(int tick, float rain, float snow) {
        var v = AtmosphereNow.Player.CALM.toVector();
        v[0] = rain;
        v[1] = snow;
        var p = AtmosphereNow.Player.of(v);
        return new AtmosphereNow(true, 1, 1, tick, tick, 0, 1, 1, false, null, null, 0, 0, p, p, List.of(), List.of());
    }

    @Test void firstVisibleFlakeAtEitherSiteStillVetoesLightRainConfirmation() {
        float edge = .088f;
        var gate = new CameraRain();
        int ticks = LocalWeatherPackets.SEND_TICKS;
        for (int i = 0; i < ticks; i++) {
            gate.update(sample(i, .12f, Math.nextDown(edge)), this, this, 0, 64, 0, true, .66f);
            assertEquals(i == ticks - 1, gate.visible(this));
        }
        for (boolean atEye : new boolean[]{true, false}) {
            var liquid = sample(0, .12f, 0).camera();
            var mix = sample(0, .12f, edge).camera();
            for (int i = ticks; i < 3 * ticks; i++) {
                var now = new AtmosphereNow(true, 1, 1, i, i, 0, 1, 1, false, null, null, 0, 0,
                        atEye ? mix : liquid, atEye ? liquid : mix, List.of(), List.of());
                gate.update(now, this, this, 0, 64, 0, true, .66f);
                assertFalse(gate.visible(this));
            }
            gate.clear();
        }
    }

    @Test void minorityFlakesMaskButDoNotRestartAnEstablishedLightShower() {
        int ticks = LocalWeatherPackets.SEND_TICKS;
        for (boolean atEye : new boolean[]{true, false}) {
            var gate = new CameraRain();
            for (int i = 0; i < ticks; i++)
                gate.update(sample(i, .136f, .079f), this, this, 8, 81.62, 8, true, .67f);
            assertTrue(gate.visible(this));
            var mixed = sample(0, .120f, .097f).camera();
            var liquid = sample(0, .120f, .079f).camera();
            for (int i = ticks; i < ticks + 101; i++) {
                var n = new AtmosphereNow(true, 1, 1, i, i, 0, 1, 1, false, null, null, 0, 0,
                        atEye ? mixed : liquid, atEye ? liquid : mixed, List.of(), List.of());
                gate.update(n, this, this, 8, 81.62, 8, true, .67f);
                assertFalse(gate.visible(this));
            }
            gate.update(sample(ticks + 101, .128f, .087f), this, this, 8, 81.62, 8, true, .67f);
            assertTrue(gate.visible(this), "liquid stayed dominant throughout");
            gate.update(sample(ticks + 102, .128f, .087f), this, this, 8, 81.62, 8, true, -1);
            assertFalse(gate.visible(this));
        }
    }

    @Test void flakesCannotFinishAPartialStartOrBridgeARealPhaseChange() {
        int ticks = LocalWeatherPackets.SEND_TICKS;
        for (String stop : List.of("partial", "equal", "snow", "lost", "gap", "dry", "clear")) {
            var gate = new CameraRain();
            int begin = stop.equals("partial") ? 1 : 0;
            for (int i = begin; i < ticks; i++)
                gate.update(sample(i, .12f, .079f), this, this, 8, 81.62, 8, true, .67f);
            assertEquals(begin == 0, gate.visible(this));
            float snow = stop.equals("equal") ? .12f : stop.equals("snow") ? .14f : .097f;
            int time = stop.equals("gap") ? ticks + 2 : ticks;
            gate.update(sample(time, .12f, snow), this, this, 8, 81.62, 8, !stop.equals("lost"),
                    stop.equals("dry") ? .12f : .67f);
            assertFalse(gate.visible(this));
            if (stop.equals("clear")) gate.clear();
            for (int i = 1; i <= ticks; i++) {
                gate.update(sample(time + i, .12f, .079f), this, this, 8, 81.62, 8, true, .67f);
                assertEquals(i == ticks, gate.visible(this), stop);
            }
        }
    }

    @Test void requireContinuousLocalLiquidAndNeverConvertTheLightStartIntoStormHistory() {
        var gate = new CameraRain();
        int ticks = LocalWeatherPackets.SEND_TICKS;
        for (int tick = 0; tick < ticks; tick++) {
            for (int i = 0; i < 3; i++) gate.update(sample(tick, .12f, 0), this, this, 0, 64, 0, true, .66f);
            assertEquals(tick == ticks - 1, gate.visible(this));
        }
        gate.update(sample(ticks, .12f, 0), this, this, 0, 64, 0, true, .15f);
        assertFalse(gate.visible(this));
        for (int tick = 1; tick <= ticks * 4; tick++) {
            gate.update(sample(ticks + tick, .12f, 0), this, this, tick / ticks * 32, 64, 0, true, .66f);
            assertFalse(gate.visible(this));
            if (tick % ticks == 0) gate.clear();
        }
        for (int tick = 0; tick < 200; tick++) {
            float rain = tick < 60 ? .08f : .12f;
            var n = sample(tick, rain, tick >= 60 && tick < 120 ? .25f : 0);
            gate.update(n, this, this, 0, 64, 0, true, tick >= 120 ? -1 : .66f);
            assertFalse(gate.visible(this));
        }
        gate.update(sample(200, .16f, 0), this, this, 0, 64, 0, true, -1);
        assertTrue(gate.visible(this));
        gate.update(sample(201, .12f, 0), this, this, 0, 64, 0, true, -1);
        assertTrue(gate.visible(this));
        gate.update(sample(202, .12f, 0), this, this, 0, 64, 0, false, .7f);
        assertFalse(gate.visible(this));
    }

    @Test void alternatingTimePacketDelaysCannotStarveAContinuousShower() {
        var gate = new CameraRain();
        int observations = 0, last = -1;
        // Each second time packet arrives one client tick later. A repeated tick is
        // followed by a +2 correction on the next synchronization, every 40 ticks.
        for (int tick = 0; tick < 160; tick++) {
            int game = tick % 40 > 20 ? tick - 1 : tick;
            gate.update(sample(game, .12f, 0), this, this, tick * .2, 65 + tick / 8, 8, true, .38f);
            if (last != game) observations++;
            last = game;
            assertEquals(observations >= LocalWeatherPackets.SEND_TICKS, gate.visible(this), "tick " + tick);
        }
    }

    @Test void theSkippedTickDoesNotCountTowardConfirmation() {
        var gate = new CameraRain();
        int ticks = LocalWeatherPackets.SEND_TICKS;
        for (int i = 0; i < ticks; i++) {
            int game = i < 12 ? i : i + 1;
            gate.update(sample(game, .12f, 0), this, this, 0, 64, 0, true, .38f);
            assertEquals(i == ticks - 1, gate.visible(this));
        }
    }

    @Test void aSmallClockCorrectionDoesNotBridgeLostRainOrALargerGap() {
        for (String stop : List.of("gap", "rewind", "move", "dry", "snow", "moisture", "window")) {
            var gate = new CameraRain();
            int ticks = LocalWeatherPackets.SEND_TICKS;
            for (int i = 0; i < ticks; i++)
                gate.update(sample(i, .12f, 0), this, this, 0, 64, 0, true, .38f);
            assertTrue(gate.visible(this));
            int game = stop.equals("gap") ? ticks + 2 : stop.equals("rewind") ? ticks - 2 : ticks + 1;
            var next = sample(game, stop.equals("dry") ? 0 : .12f, stop.equals("snow") ? .2f : 0);
            gate.update(next, this, this, stop.equals("move") ? 32 : 0, 64, 0,
                    !stop.equals("window"), stop.equals("moisture") ? .12f : .38f);
            assertFalse(gate.visible(this), stop);
        }
    }

    @Test void sustainedIntermediateShowerIsVisibleButDoesNotOpenTheDryBand() {
        // Small 1 at (2776, -3944) has real light rain at .380442 regional moisture.
        var gate = new CameraRain();
        int ticks = LocalWeatherPackets.SEND_TICKS;
        int tick = 0;
        for (int i = 0; i < ticks; i++) {
            gate.update(sample(tick++, .12f, 0), this, this, 0, 64, 0, true, .380442f);
            assertEquals(i == ticks - 1, gate.visible(this));
        }
        for (float m : new float[]{.30f, .29f, -1, Float.NaN}) {
            for (int i = 0; i <= ticks; i++) {
                gate.update(sample(tick++, .12f, 0), this, this, 0, 64, 0, true, m);
                assertFalse(gate.visible(this));
            }
        }
    }
}
