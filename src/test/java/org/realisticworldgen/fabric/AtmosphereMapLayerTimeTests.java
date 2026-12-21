package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereService.AtmosphereSnapshot;
import org.realisticworldgen.fabric.AtmosphereService.Health;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.atmosphere.*;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereMapPackets.*;

class AtmosphereMapLayerTimeTests {
    private static WeatherFrame frame(int step, float low, float mid, float rate, float liquid) {
        var grid = new AtmosGrid(1, 32, 512, 1, 16384, Topology.BOUNDED);
        var state = new AtmosState(step, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        Arrays.fill(d.cloudLow, low);
        Arrays.fill(d.cloudMid, mid);
        Arrays.fill(d.cloudHigh, low / 2);
        Arrays.fill(d.precip, rate);
        Arrays.fill(d.rainFrac, liquid);
        Arrays.fill(d.hMeanY, 63);
        Arrays.fill(d.tDay, 15);
        Arrays.fill(state.ts, 15);
        Arrays.fill(state.ta, 8);
        return FrameQuantizer.build(state, d, grid, 847, 0, 0, 0);
    }

    private static AtmosphereSnapshot snapshot(WeatherFrame a, WeatherFrame b, WeatherFrame ahead) {
        return new AtmosphereSnapshot(Health.RUNNING, "fixture", a, b, ahead, 3, 100, 100,
                Long.MIN_VALUE, 3, 0, 0, 0, 0, 0, 0, 0, null, null, null);
    }

    @Test void liveSkyAndDeliveredRainMatchTheMapDuringOnsetAndClearing() {
        var a = frame(1, 0, 0, 0, 0);
        var b = frame(2, .8f, 0, .04f, 1);
        var ahead = frame(3, 0, 0, 0, 0);
        var snapshot = snapshot(a, b, ahead);
        for (int span : new int[]{512, 16384}) {
            for (int tick : new int[]{100, 140, 180, 199, 200, 220, 260, 299, 300}) {
                State p = answer(new Request(1, 0, 0, span), "test", tick, snapshot);
                int m = p.grid() / 2;
                double at = .5 * p.span() / p.grid();
                var pair = AtmosphereWeatherAdapter.framesAt(snapshot, tick);
                var sky = new WeatherSample();
                sky.textureless = true;
                WeatherSampler.sample(pair.a(), pair.b(), at, 64, at, 63, tick, sky);
                var point = pair.sample(at, 64, at, 63, null);
                assertEquals(quantize(sky.cloudLow) & 255, p.lowCloud(m, m), 1);
                assertEquals(quantize(sky.cloudHigh) & 255, p.highCloud(m, m), 1);
                assertEquals(strengthOf(precipByte(point.rainMmPerTick, 1) & 255), p.strength(m, m));
                if (p.strength(m, m) > 0) assertEquals(RAIN, p.phase(m, m));
            }
        }
    }

    @Test void blendBeforeDeckSelectionAndUseOnlyDeliveredWaterForPhase() {
        var a = frame(1, 1, 0, .01f, 1);
        var b = frame(2, 0, 1, .05f, 0);
        var p = answer(new Request(1, 0, 0, 512), "test", 150, snapshot(a, b, null));
        assertEquals(128, p.lowCloud(0, 0));
        assertEquals(SNOW, p.phase(0, 0));
    }

    @Test void overviewRetainsANarrowShowerAndTheWetFramesPhase() {
        var grid = new AtmosGrid(1, 256, 512, 1, 131072, Topology.WRAPPED);
        var d = new AtmosDiagnostics(grid.count());
        Arrays.fill(d.rainFrac, 1);
        var a = FrameQuantizer.build(new AtmosState(1, 100, grid.count()), d, grid, 847, 0, 0, 0);
        d.precip[0] = .01f;
        d.rainFrac[0] = 0;
        d.cloudHigh[0] = 1;
        var b = FrameQuantizer.build(new AtmosState(2, 100, grid.count()), d, grid, 847, 0, 0, 0);
        var p = answer(new Request(1, 0, 0, grid.side()), "test", 150, snapshot(a, b, null));
        // The native shower exceeds MIN_RATE even though its four-cell average does not.
        assertTrue(p.strength(0, 0) > 0);
        assertEquals(SNOW, p.phase(0, 0));
        assertEquals(32, p.highCloud(0, 0));
        assertEquals(0, p.strength(1, 0));
    }

    @Test void heldAndExactFramesKeepTheirOriginalBytes() {
        var a = frame(1, .2f, 0, .01f, 0);
        var b = frame(2, 0, .8f, .04f, 1);
        var view = new Request(1, 0, 0, 512);
        for (int tick : new int[]{80, 100, 200, 20200}) {
            var held = answer(view, "test", tick, snapshot(a, b, null));
            assertArrayEquals(build(view, "test", tick, tick <= 100 ? a : b).layers(), held.layers());
        }
    }
}
