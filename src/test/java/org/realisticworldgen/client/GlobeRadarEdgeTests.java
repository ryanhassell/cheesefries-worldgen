package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.MapStyle;
import org.realisticworldgen.fabric.AtmosphereMapPackets.State;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereMapPackets.*;

class GlobeRadarEdgeTests {
    private static final int SIDE = 16384, SIZE = 384, GRID = 64;

    private static MapRaster.Camera view(boolean wrap, boolean flat) {
        return new MapRaster.Camera(flat, 2.7082009910013234, .21228725319012776, 1.35,
                0, 0, SIDE, SIDE, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4,
                wrap ? MapProjection.wrapped(SIDE) : MapProjection.bounded(SIDE));
    }

    private static State weather(int west, int east) {
        return weather(west, east, 104);
    }

    private static State weather(int west, int east, int low) {
        byte[] data = new byte[GRID * GRID * 3];
        for (int i = 0; i < GRID * GRID; i++) {
            data[3 * i] = (byte) low;
            data[3 * i + 2] = (byte) (i % GRID < GRID / 2 ? west : east);
        }
        return new State(1, "test", 0, 0, 0, 0, SIDE, GRID, data, new byte[0], new byte[0]);
    }

    @Test void oneSidedRainFadesIntoItsCloudWithoutWetPixelsAcrossTheBorder() {
        var cam = view(false, false);
        int rain = 16 << 2 | RAIN;
        int[] dry = new int[SIZE * SIZE], wet = dry.clone(), both = dry.clone();
        PlanetWeatherRaster.paint(dry, SIZE, cam, weather(0, 0));
        var field = PlanetWeatherRaster.paintSheet(wet, SIZE, cam, weather(rain, 0));
        PlanetWeatherRaster.paint(both, SIZE, cam, weather(rain, rain));
        // Real 1.35x pose. Find the closing meridian by picking, independent of the shader.
        int y = 242, boundary = 0;
        while (boundary < SIZE) {
            double[] pos = MapRaster.unproject(SIZE, cam, boundary + .5, y + .5);
            if (pos != null && pos[0] < -SIDE * .49) break;
            boundary++;
        }
        assertTrue(boundary > 0 && boundary < SIZE - 10);
        int i = SIZE * y + boundary;
        assertEquals(dry[i - 1], wet[i - 1]);
        assertTrue((dry[i] >>> 24) > 0);
        assertTrue(Math.abs(red(wet[i]) - red(dry[i])) < 12, "unnatural hard radar edge");
        assertTrue(Math.abs(red(wet[i + 3]) - red(dry[i + 3])) > 12);
        assertEquals(both[i + 9], wet[i + 9]);
        assertTrue(Math.abs(red(both[i]) - red(dry[i])) > 40, "no stripe in continuous rain");
        assertEquals(65 / 255f, field.inspect(cam, -SIDE / 2 + 1, 700).rate, .0001f);
        assertEquals(0, field.inspect(cam, SIDE / 2 - 1, 700).rate);
    }

    @Test void standaloneShowersRemainVisibleAtTheLastBoundedPixel() {
        var cam = view(false, false);
        int y = 242, boundary = 0;
        while (boundary < SIZE) {
            var point = MapRaster.unproject(SIZE, cam, boundary + .5, y + .5);
            if (point != null && point[0] < -SIDE * .49) break;
            boundary++;
        }
        assertTrue(boundary > 0 && boundary < SIZE);
        int i = SIZE * y + boundary;
        for (int phase : new int[]{ RAIN, SNOW }) {
            int wet = 16 << 2 | phase;
            var edge = new int[SIZE * SIZE];
            var full = edge.clone();
            PlanetWeatherRaster.paint(edge, SIZE, cam, weather(wet, 0, 0));
            PlanetWeatherRaster.paint(full, SIZE, cam, weather(wet, wet, 0));
            assertTrue((edge[i] >>> 24) > 40);
            assertEquals(full[i], edge[i]);
            assertEquals(0, edge[i - 1]);
        }
    }

    @Test void denseCloudDoesNotAcquireAnOpacityStepUnderFadingRadar() {
        var cam = view(false, false);
        var rain = weather(16 << 2 | RAIN, 0, 230);
        var dry = weather(0, 0, 230);
        var a = new int[SIZE * SIZE];
        var b = a.clone();
        PlanetWeatherRaster.paint(a, SIZE, cam, dry);
        PlanetWeatherRaster.paint(b, SIZE, cam, rain);
        int samples = 0;
        for (int x = 0; x < SIZE; x++) {
            double[] p = MapRaster.unproject(SIZE, cam, x + .5, 242.5);
            if (p != null && p[0] < -SIDE / 2 + 16) {
                int i = SIZE * 242 + x;
                assertTrue((a[i] >>> 24) > 160);
                assertTrue(Math.abs((a[i] >>> 24) - (b[i] >>> 24)) <= 8);
                samples++;
            }
        }
        assertEquals(1, samples);
    }

    @Test void wrappedAndRegionalReadingsKeepTheirOwnBoundaryRules() {
        var packet = weather(42 << 2 | SNOW, 0);
        for (boolean flat : new boolean[]{true, false}) {
            var cam = view(true, flat);
            var field = PlanetWeatherRaster.paintSheet(new int[SIZE * SIZE], SIZE, cam, packet);
            var reading = field.inspect(cam, SIDE / 2 - 1, 0);
            assertTrue(reading.rate > .1f);
            assertEquals(SNOW, reading.phase());
        }
        var flat = view(false, true);
        var full = new int[SIZE * SIZE];
        var half = full.clone();
        PlanetWeatherRaster.paint(full, SIZE, flat, weather(42 << 2 | SNOW, 42 << 2 | SNOW));
        PlanetWeatherRaster.paint(half, SIZE, flat, packet);
        assertEquals(full[0], half[0]);
    }

    private static int red(int color) { return color >> 16 & 255; }
}
