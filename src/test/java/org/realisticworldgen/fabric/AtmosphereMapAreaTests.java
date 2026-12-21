package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.atmosphere.AtmosDiagnostics;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereMapPackets.*;
import static org.realisticworldgen.planet.PlanetConfig.Topology.*;

class AtmosphereMapAreaTests {
    private static WeatherFrame frame(AtmosGrid g, AtmosDiagnostics d) {
        return FrameQuantizer.build(new AtmosState(390, 100, d.count), d, g, 847, 0, 0, 0);
    }

    private static WeatherFrame band(AtmosGrid g, int column) {
        var d = new AtmosDiagnostics(g.count());
        for (int i = column; i < g.count(); i += g.n()) {
            d.cloudLow[i] = d.cloudHigh[i] = 1;
            d.precip[i] = .04f;
            d.rainFrac[i] = 1;
        }
        return frame(g, d);
    }

    private static State view(WeatherFrame f, int x, int width) {
        return build(new Request(1, x, 0, width), "test", f.tick(), f);
    }

    @Test void largeKeepsBothBandAlignmentsAcrossPanAndTierChange() {
        var g = AtmosGrid.of(PlanetConfig.Size.LARGE.config());
        var f = band(g, 128);
        var even = view(f, 0, g.side());
        var odd = view(band(g, 129), 0, g.side());
        assertEquals(MAX_GRID * MAX_GRID * LAYERS, even.layers().length);
        assertArrayEquals(even.layers(), odd.layers());
        for (State p : new State[]{even, view(f, -1, g.side()), view(f, 0, 116508), view(f, 0, 116509)}) {
            int x = p.grid() / 2;
            int cover = p.span() / p.grid() == 1024 ? 255 : 128;
            for (int z = 0; z < p.grid(); z++) {
                assertEquals(cover, p.lowCloud(x, z));
                assertEquals(cover, p.highCloud(x, z));
                assertTrue(p.strength(x, z) > 0);
                assertEquals(RAIN, p.phase(x, z));
                assertEquals(0, p.strength(x - 1, z));
            }
        }
    }

    private static State overview(WeatherFrame f, int x) {
        int side = (int) (f.globalCellsX() * f.cellWidth());
        return new State(1, "test", f.tick(), 0, x, 0, side, 16,
                layers(f, x, 0, side, 16), new byte[0], new byte[0]);
    }

    @Test void fourByFourFootprintsKeepAllFourBandAlignments() {
        var g = AtmosGrid.of(PlanetConfig.Size.MEDIUM.config());
        for (int col = 32; col < 36; col++) {
            var p = overview(band(g, col), 0);
            assertEquals(64, p.lowCloud(8, 8));
            assertEquals(64, p.highCloud(8, 8));
            assertTrue(p.strength(8, 8) > 0);
            assertEquals(0, p.strength(9, 8));
        }
    }

    @Test void fractionalFootprintsWrapOrCropAndRenormalize() {
        var bounded = new AtmosGrid(1, 32, 1024, 1, 32768, BOUNDED);
        var wrapped = new AtmosGrid(1, 32, 1024, 1, 32768, WRAPPED);
        var clipped = overview(band(bounded, 31), -512);
        var seam = overview(band(wrapped, 31), -512);
        assertEquals(0, clipped.lowCloud(0, 0));
        assertEquals(64, seam.lowCloud(0, 0));
        assertEquals(64, seam.lowCloud(15, 0));
        assertEquals(0, seam.lowCloud(1, 0));
        var uniform = new AtmosDiagnostics(bounded.count());
        Arrays.fill(uniform.cloudLow, 1);
        assertEquals(255, overview(frame(bounded, uniform), -512).lowCloud(0, 0));
    }

    @Test void averageLinearRainBeforeStrengthAndWeightPhaseByWater() {
        var g = new AtmosGrid(1, 32, 1024, 1, 32768, BOUNDED);
        var d = new AtmosDiagnostics(g.count());
        d.cloudLow[0] = d.cloudMid[1] = 1;
        d.precip[0] = .004f;
        d.rainFrac[0] = 1;
        d.precip[2] = d.precip[3] = .04f;
        d.rainFrac[2] = 1;
        d.precip[4] = .04f;
        d.precip[5] = .004f;
        d.rainFrac[4] = 1;
        d.precip[6] = .001f;
        var f = frame(g, d);
        var p = overview(f, 0);
        assertEquals(128, p.lowCloud(0, 0));
        assertEquals(24, p.strength(0, 0));
        assertEquals(RAIN, p.phase(0, 0));
        assertEquals(MIXED, p.phase(1, 0));
        assertEquals(RAIN, p.phase(2, 0));
        assertEquals(0, p.strength(3, 0));
        var nativeView = view(f, 0, g.side());
        assertEquals(255, nativeView.lowCloud(0, 0));
        assertTrue(nativeView.strength(0, 0) > p.strength(0, 0));
        assertEquals(0, nativeView.strength(1, 0));
    }
}
