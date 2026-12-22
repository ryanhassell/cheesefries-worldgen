package org.realisticworldgen.client;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.MapStyle;
import org.realisticworldgen.fabric.AtmosphereMapPackets.State;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereMapPackets.*;

class PlanetWeatherRasterTests {
    private static final int SIDE = 65536, SIZE = 128, N = 16;

    private static MapRaster.Camera view(boolean regional, boolean wrap, double x, double z, int span) {
        return new MapRaster.Camera(regional, regional ? 0 : x, regional ? 0 : z, 1.1, x, z, span,
                SIDE, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(MapStyle.Palette.NATURAL), 0,
                wrap ? MapProjection.wrapped(SIDE) : MapProjection.bounded(SIDE));
    }

    private static State sample(int cx, int cz, int span, byte[] layers) {
        return new State(1, "overworld", 0, 0, cx, cz, span, N, layers, new byte[0], new byte[0]);
    }

    private static byte[] uniform(int low, int high, int amount, int phase) {
        byte[] layers = new byte[N * N * 3];
        for (int i = 0; i < layers.length; i += 3) {
            layers[i] = (byte) low;
            layers[i + 1] = (byte) high;
            layers[i + 2] = (byte) (amount << 2 | phase);
        }
        return layers;
    }

    private static int[] paint(MapRaster.Camera camera, State state, int background) {
        int[] pixels = new int[SIZE * SIZE];
        Arrays.fill(pixels, background);
        PlanetWeatherRaster.paint(pixels, SIZE, camera, state);
        return pixels;
    }

    @Test void calmNeverTouchesTheDestination() {
        State calm = sample(0, 0, SIDE, uniform(0, 0, 0, RAIN));
        var camera = view(true, true, 0, 0, SIDE);
        for (int base : new int[]{0, 0x7f233456, 0xff8090af}) {
            assertTrue(Arrays.stream(paint(camera, calm, base)).allMatch(pixel -> pixel == base));
        }
        assertTrue(Arrays.stream(paint(camera, null, 0)).allMatch(pixel -> pixel == 0));
    }

    @Test void transparentLayerCompositesLikeDirectPainting() {
        State weather = sample(0, 0, SIDE, uniform(124, 85, 13, RAIN));
        var camera = view(true, false, 0, 0, SIDE);
        int base = 0xff2d3e6c;
        int[] foreground = paint(camera, weather, 0), direct = paint(camera, weather, base);
        for (int i = 0; i < foreground.length; i++) {
            int alpha = foreground[i] >>> 24;
            assertTrue(alpha > 0 && alpha < 255);
            assertEquals(255, direct[i] >>> 24);
            for (int shift = 0; shift < 24; shift += 8) {
                int channel = ((foreground[i] >> shift & 255) * alpha + (base >> shift & 255) * (255 - alpha) + 127) / 255;
                assertEquals(channel, direct[i] >> shift & 255);
            }
        }
    }

    @Test void globeFootprintMatchesMapPickingAtDifferentAngles() {
        State storm = sample(0, 0, SIDE, uniform(0, 0, 63, RAIN));
        for (double yaw : new double[]{0, -.51, Math.PI / 2, 3.05}) {
            var camera = view(false, true, yaw, yaw == 0 ? 0 : .46, SIDE);
            int[] pixels = paint(camera, storm, 0);
            for (int i = 0; i < pixels.length; i++) {
                boolean hit = MapRaster.unproject(SIZE, camera, i % SIZE + .5, i / SIZE + .5) != null;
                assertEquals(hit, pixels[i] != 0);
            }
        }
    }

    @Test void tiltedGlobeUsesTheSameGeographicSampleFootprintAsTheMap() {
        int x = 4096, z = -8192, span = SIDE / 4;
        State local = sample(x, z, span, uniform(0, 0, 40, SNOW));
        var camera = view(false, false, -.39, .43, SIDE);
        int[] pixels = paint(camera, local, 0);
        assertTrue(Arrays.stream(pixels).filter(pixel -> pixel != 0).count() > 500);
        for (int i = 0; i < pixels.length; i++) {
            double[] p = MapRaster.unproject(SIZE, camera, i % SIZE + .5, i / SIZE + .5);
            assertEquals(p != null && Math.abs(p[0] - x) < span / 2 && Math.abs(p[1] - z) < span / 2, pixels[i] != 0);
        }
    }

    @Test void quarterFaceAnglesPutSmallWeatherWindowsUnderTheCursor() {
        int size = 201, centre = size / 2;
        var cam = view(false, false, 0, 0, SIDE);
        int halfRadius = (int) Math.round(size * org.realisticworldgen.atlas.MapCamera.GLOBE_SCALE * cam.zoom() * .5);
        // Half way from a face centre to an edge is 22.5 degrees. The same
        // angle spans twice as many world blocks along Z as it does along X.
        for (int[] axis : new int[][]{{1,0}, {-1,0}, {0,1}, {0,-1}}) {
            int x = axis[0] * SIDE / 16, z = axis[1] * SIDE / 8;
            int px = centre + axis[0] * halfRadius, py = centre + axis[1] * halfRadius;
            var local = sample(x, z, SIDE / 64, uniform(0, 0, 40, SNOW));
            int[] pixels = new int[size * size];
            var field = PlanetWeatherRaster.paintSheet(pixels, size, cam, local);
            var hit = MapRaster.unproject(size, cam, px + .5, py + .5);
            assertNotNull(hit);
            var reading = field.inspect(cam, hit[0], hit[1]);
            assertNotNull(reading);
            assertEquals(SNOW, reading.phase());
            assertNotEquals(0, pixels[py * size + px]);
            assertEquals(0, pixels[centre * size + centre]);
        }
    }

    @Test void partialPacketSpansBothSeamsAndClipsAtItsOwnBounds() {
        int edge = SIDE / 2, span = SIDE / 4;
        State packet = sample(edge - 1024, edge - 1024, span, uniform(0, 0, 32, RAIN));
        int[] a = paint(view(true, true, -edge, -edge, 2 * span), packet, 0);
        int[] b = paint(view(true, true, edge, edge, 2 * span), packet, 0);
        assertArrayEquals(a, b);
        assertEquals(SIZE * SIZE / 4, Arrays.stream(a).filter(pixel -> pixel != 0).count());
        int[] bounded = paint(view(true, false, -edge, -edge, 2 * span), packet, 0);
        assertTrue(Arrays.stream(bounded).allMatch(pixel -> pixel == 0));
    }

    @Test void fullWorldWrapsCloudEdgesButLocalWindowsDoNotRepeat() {
        byte[] storm = uniform(0, 0, 0, RAIN);
        for (int row = 0; row < N; row++) storm[row * N * 3 + 2] = (byte) (63 << 2 | RAIN);
        State full = sample(0, 0, SIDE, storm);
        int last = SIZE * (SIZE / 2 + 1) - 1;
        int[] wrapped = paint(view(true, true, 0, 0, SIDE), full, 0);
        assertTrue((wrapped[last] >>> 24) > 0);
        assertEquals(0, paint(view(true, false, 0, 0, SIDE), full, 0)[last]);
        State local = sample(0, 0, SIDE / 2, storm);
        assertEquals(0, paint(view(true, true, 0, 0, SIDE / 2), local, 0)[last]);
    }

    @Test void sameWorldPointKeepsItsTextureDuringPan() {
        State state = sample(0, 0, SIDE, uniform(133, 95, 12, SNOW));
        int[] a = paint(view(true, true, 0, 0, SIDE), state, 0);
        int[] b = paint(view(true, true, SIDE / SIZE, 0, SIDE), state, 0);
        for (int i = 0; i < a.length; i++) {
            if (i % SIZE > 0 && i % SIZE < SIZE - 1) assertEquals(a[i + 1], b[i]);
        }
    }

    @Test void isolatedShowersHaveGraduatedEdgesAndNoDistantEchoes() {
        byte[] layers = uniform(0, 0, 0, SNOW);
        layers[((N / 2) * N + N / 2) * 3 + 2] = (byte) (63 << 2 | RAIN);
        State state = sample(0, 0, SIDE, layers);
        int[] pixels = paint(view(true, false, 0, 0, SIDE), state, 0);
        assertTrue(Arrays.stream(pixels).map(p -> p >>> 24).distinct().count() > 40);
        assertTrue(Arrays.stream(pixels).filter(p -> p != 0).count() < 500);
        assertEquals(0, pixels[0]);
        assertTrue(Arrays.stream(pixels).allMatch(p -> (p >> 16 & 255) < 100));
    }

    @Test void rainSnowAndHighCloudHaveSeparateVisualCues() {
        var camera = view(true, true, 0, 0, SIDE);
        int[] rain = paint(camera, sample(0, 0, SIDE, uniform(0, 0, 56, RAIN)), 0);
        int[] snow = paint(camera, sample(0, 0, SIDE, uniform(0, 0, 56, SNOW)), 0);
        int[] mixed = paint(camera, sample(0, 0, SIDE, uniform(0, 0, 56, MIXED)), 0);
        int[] high = paint(camera, sample(0, 0, SIDE, uniform(0, 220, 0, SNOW)), 0);
        for (int i = 0; i < rain.length; i++) {
            assertTrue((rain[i] >> 16 & 255) < (mixed[i] >> 16 & 255));
            assertTrue((mixed[i] >> 16 & 255) < (snow[i] >> 16 & 255));
            assertTrue((high[i] >>> 24) <= 82);
        }
        assertTrue(Arrays.stream(high).anyMatch(p -> p != 0));
        assertTrue(Arrays.stream(snow).anyMatch(p -> (p >> 16 & 255) > 230));
        assertTrue(Arrays.stream(snow).anyMatch(p -> (p >> 16 & 255) < 190));
    }

    @Test void quarterCoverStaysConnectedAtEveryScale() {
        State uniform=sample(0,0,SIDE,uniform(64,0,0,RAIN));
        for(int span:new int[]{SIDE, SIDE/4, SIDE/32}) {
            int[] pixels=paint(view(true,false,0,0,span),uniform,0);
            assertTrue(Arrays.stream(pixels).allMatch(p -> (p >>> 24)>0));
            assertTrue(Arrays.stream(pixels).distinct().count()>25);
        }
    }

    @Test void colorAndOpacityMatchFloatRoundingAcrossEveryByteBoundary() {
        for (int i = 0; i < 255; i++) {
            float half = i + .5f;
            for (float value : new float[]{i, Math.nextDown(half), half, Math.nextUp(half), i + 1})
                assertEquals(Math.round(value), PlanetWeatherRaster.channel(value));
        }
    }
}
