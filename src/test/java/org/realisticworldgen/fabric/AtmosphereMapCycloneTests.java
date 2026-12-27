package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.MapStyle;
import org.realisticworldgen.client.PlanetWeatherRaster;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.atmosphere.AtmosDiagnostics;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.AtmosTropical;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.TropicalCyclone;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereMapPackets.*;

class AtmosphereMapCycloneTests {
    @Test void localHeavyThresholdTracksTheFirstHeavyWireBin() {
        for (int i = 0; i <= 10000; i++) {
            double rate = i / 100000.0;
            int value = Byte.toUnsignedInt(AtmosphereMapPackets.precipByte(rate, 1));
            assertEquals(AtmosphereMapPackets.strengthOf(value) > 193,
                    rate >= AtmosphereMapPackets.HEAVY_RAIN_RATE);
        }
    }

    private static final int SIDE = 65536;
    private static final Request VIEW = new Request(7, 0, 0, 12288);

    private static WeatherFrame storm(int x, int z, int speed, boolean wet) {
        return storm(x, z, speed, wet, 1);
    }

    private static WeatherFrame storm(int x, int z, int speed, boolean wet, int step) {
        var grid = new AtmosGrid(1, 64, 1024, 1, SIDE, Topology.WRAPPED);
        var state = new AtmosState(step, 100, grid.count());
        var c = AtmosTropical.born(7, 0, x, z);
        c.vmax = speed;
        c.rmw = 1024;
        c.stage = speed > 40 ? TropicalCyclone.Stage.HURRICANE : TropicalCyclone.Stage.DISTURBANCE;
        c.b = 1.5;
        state.cyclones.add(c);
        var d = new AtmosDiagnostics(grid.count());
        // Off-node eyes can be surrounded by four overcast columns.
        Arrays.fill(d.cloudHigh, 1);
        Arrays.fill(d.cloudMid, .85f);
        for (int i = 0; i < d.count; i++) {
            if (wet) {
                d.precip[i] = .03f;
                d.rainFrac[i] = (i % 3) * .5f;
            }
            if (Math.hypot(grid.x(i) - 32, grid.z(i) - 32) > 2) {
                d.cloudMid[i] = .1f;
                d.cloudHigh[i] = .15f;
            }
        }
        return FrameQuantizer.build(state, d, grid, 847, 0, 0, 0);
    }

    @Test void filteredEyeRemainsDistinctAtCellCentresAndCorners() {
        int size = 384;
        for (int offset : new int[]{0, 512}) {
            var f = storm(offset, offset, 55, false);
            var p = build(VIEW, "test", 100, f);
            var camera = new MapRaster.Camera(true, 0, 0, 1, p.centerX(), p.centerZ(), p.span(),
                    SIDE, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(MapStyle.Palette.NATURAL),
                    0, MapProjection.wrapped(SIDE));
            int[] pixels = new int[size * size];
            PlanetWeatherRaster.paint(pixels, size, camera, p);
            int mid = size / 2 + offset * size / p.span();
            int eye = pixels[mid * size + mid] >>> 24;
            int wall = pixels[mid * size + mid + 1024 * size / p.span()] >>> 24;
            assertTrue(wall >= 110 && eye + 25 < wall, "eye " + eye + " wall " + wall);
            assertTrue(p.highCloud(8, 8) < 25 && p.lowCloud(8, 8) < 25);
        }
    }

    @Test void rainAndStormMarkerStayIntactAndOuterGapsSurvive() {
        var f = storm(0, 0, 55, true);
        var p = build(VIEW, "test", 100, f);
        assertEquals(CELL_BYTES, p.cells().length);
        assertEquals(CYCLONE, p.storm(0).kind());
        assertEquals(f.vortices()[0].r17(), p.storm(0).radius());
        byte[] actual = p.layers();
        byte[] original = layers(f, p.centerX(), p.centerZ(), p.span(), p.grid());
        assertEquals(original.length, actual.length);
        for (int i = 2; i < actual.length; i += LAYERS) assertEquals(original[i], actual[i]);
        int gaps = 0;
        for (int j = 0; j < p.grid(); j++) for (int i = 0; i < p.grid(); i++) {
            double q = Math.hypot(i - 7.5, j - 7.5);
            if (q > 3 && q < 4 && p.highCloud(i, j) < 65 && p.lowCloud(i, j) < 45) gaps++;
        }
        assertTrue(gaps > 0);
    }

    @Test void weakDisturbanceCannotOpenAnEyeOrFillTheCanopy() {
        var f = storm(0, 0, 12, false);
        var p = build(VIEW, "test", 100, f);
        assertArrayEquals(layers(f, p.centerX(), p.centerZ(), p.span(), p.grid()), p.layers());
    }

    @Test void subcellEyeMovesWithTheInterpolatedMarker() {
        var a = storm(0, 0, 55, false, 1);
        var b = storm(64, 0, 55, false, 2);
        var frames = new AtmosphereService.AtmosphereSnapshot(AtmosphereService.Health.RUNNING, "test",
                a, b, b, 2, 100, 100, Long.MIN_VALUE, 2, 0, 0, 0, 0, 0, 0, 0, null, null, null);
        var view = new Request(9, 0, 0, 1600);
        for (long tick : new long[]{100, 150, 200}) {
            var p = answer(view, "test", tick, frames);
            assertEquals((tick - 100) * .64, p.storm(0).x(), .15);
            double pitch = p.span() / (double) p.grid();
            byte[] raw = layers(a, p.centerX(), p.centerZ(), p.span(), p.grid());
            int j = p.grid() / 2;
            for (int i = 0; i < p.grid(); i++) {
                double distance = Math.hypot((i + .5 - j) * pitch - p.storm(0).x(), pitch / 2);
                if (distance < 400) assertTrue(p.highCloud(i, j) < 25);
                if (distance > 600) assertTrue(p.highCloud(i, j) >= (raw[(j * p.grid() + i) * LAYERS + 1] & 255));
                if (distance > 880) assertEquals(255, p.highCloud(i, j));
            }
        }
    }

    @Test void seamSplitsTheEyeAcrossBothEdges() {
        var f = storm(-SIDE / 2, 0, 55, false);
        var p = build(new Request(1, 0, 0, SIDE), "test", 100, f);
        for (int z : new int[]{31, 32}) for (int x : new int[]{0, 63}) {
            assertTrue(p.highCloud(x, z) < 25);
            assertTrue(p.lowCloud(x, z) < 25);
        }
    }
}
