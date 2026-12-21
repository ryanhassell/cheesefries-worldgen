package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereService.AtmosphereSnapshot;
import org.realisticworldgen.fabric.AtmosphereService.Health;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.atmosphere.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereMapPackets.*;

class AtmosphereOverviewReuseTests {
    private static final int N = 256, SIDE = N * 1024;
    private static final Request WORLD = new Request(1, 0, 0, SIDE);

    private static WeatherFrame frame(int step, float cover) {
        var grid = new AtmosGrid(1, N, 1024, 1, SIDE, Topology.WRAPPED);
        var d = new AtmosDiagnostics(grid.count());
        for (int i = 0; i < d.count; i++) {
            d.cloudLow[i] = cover;
            d.cloudMid[i] = (i % 7) * .05f;
            d.cloudHigh[i] = (i % 11) * .09f;
            d.precip[i] = i % 3 == 0 ? .04f : .001f;
            d.rainFrac[i] = (i % 5) * .25f;
        }
        return FrameQuantizer.build(new AtmosState(step, 100, grid.count()), d, grid, 847, 0, 0, 0);
    }

    private static AtmosphereSnapshot pair(WeatherFrame a, WeatherFrame b, Health health) {
        return new AtmosphereSnapshot(health, "test", a, b, null, 2, 100, 100,
                1000, 3, 0, 0, 0, 0, 0, 0, 0, null, null, null);
    }

    @Test void exactGroupsMatchTheGeneralWrappedFootprintByteForByte() {
        var f = frame(1, .5f);
        for (int grid : new int[]{128, 64}) {
            // A one-period translation forces the general overlap integrator.
            assertArrayEquals(layers(f, SIDE, -SIDE, SIDE, grid), layers(f, 0, 0, SIDE, grid));
        }
    }

    @Test void repeatedOverviewKeepsEachEnvelopeAndCannotLeakAcrossReplacements() {
        var a = frame(1, 0);
        var b = frame(2, 1);
        var live = pair(a, b, Health.RUNNING);
        var first = answer(WORLD, "first", 150, live);
        byte[] original = first.layers();
        first.layers()[0] = 0;
        var detail = answer(new Request(2, 4096, -4096, 512), "first", 150, live);
        assertTrue(detail.span() < SIDE);
        var next = answer(new Request(3, 0, 0, SIDE), "second", 150, live);
        assertEquals("second", next.dimension());
        assertEquals(3, next.token());
        assertArrayEquals(original, next.layers());
        assertEquals(128, next.lowCloud(0, 0));
        assertEquals(191, answer(WORLD, "first", 175, live).lowCloud(0, 0));
        var replacement = frame(2, .4f);
        assertEquals(77, answer(WORLD, "first", 175, pair(a, replacement, Health.RUNNING)).lowCloud(0, 0));
        assertEquals(140, answer(WORLD, "first", 175, pair(frame(1, 1), replacement, Health.RUNNING)).lowCloud(0, 0));
    }

    @Test void aPausedClockStillFadesAndAHeldClockStillAges() {
        var paused = pair(frame(1, 0), frame(2, 1), Health.PAUSED);
        var initial = answer(WORLD, "test", 220, paused, 1000);
        assertTrue(initial.strength(0, 0) > 0);
        var dry = answer(WORLD, "test", 220, paused, 2200);
        assertEquals(0, dry.strength(0, 0));
        assertEquals(initial.lowCloud(0, 0), dry.lowCloud(0, 0));
        assertEquals(21, answer(WORLD, "test", 221, paused, 2200).ageTicks());
    }
}
