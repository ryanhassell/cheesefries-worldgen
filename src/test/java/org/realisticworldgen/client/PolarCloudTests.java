package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.MapStyle;
import org.realisticworldgen.fabric.AtmosphereMapPackets.State;

import java.util.Arrays;
import java.util.function.IntBinaryOperator;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereMapPackets.*;

class PolarCloudTests {
    private static final int SIZE = 384, SIDE = 65536, N = 64;

    // Pack low, high and radar in descending bytes.
    private static State packet(IntBinaryOperator sample) {
        byte[] field = new byte[N * N * 3];
        for (int j = 0; j < N; j++) for (int i = 0; i < N; i++) {
            int value = sample.applyAsInt(i, j), index = (j * N + i) * 3;
            field[index] = (byte) (value >>> 16);
            field[index + 1] = (byte) (value >>> 8);
            field[index + 2] = (byte) value;
        }
        return new State(1, "overworld", 0, 0, 0, 0, SIDE, N, field, new byte[0], new byte[0]);
    }

    private static int[] render(State s, int size, double yaw, double pitch, boolean wrap) {
        var camera = new MapRaster.Camera(false, yaw, pitch, 1.25, 0, 0, SIDE,
                SIDE, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 0,
                wrap ? MapProjection.wrapped(SIDE) : MapProjection.bounded(SIDE));
        int[] pixels = new int[size * size];
        PlanetWeatherRaster.paint(pixels, size, camera, s);
        return pixels;
    }

    private static int centralRange(int[] pixels) {
        int mid = SIZE / 2 * SIZE + SIZE / 2;
        int min = 255, max = 0;
        for (int offset : new int[]{-SIZE - 1, -SIZE, -1, 0}) {
            int alpha = pixels[mid + offset] >>> 24;
            min = Math.min(min, alpha);
            max = Math.max(max, alpha);
        }
        return max - min;
    }

    @Test void bothPolesConvergeWithoutLosingCloudRelief() {
        for (State s : new State[]{packet((x, z) -> 0x784800),
                packet((x, z) -> x < N / 2 ? 0xeb9000 : 0)}) {
            for (int sign : new int[]{1, -1}) {
                int[] p = render(s, SIZE, .37, sign * Math.PI / 2, false);
                assertTrue(centralRange(p) < 18, "polar opacity range " + centralRange(p));
                assertTrue((p[SIZE / 2 * (SIZE + 1)] >>> 24) > 30);
                assertTrue(Arrays.stream(p).map(v -> v >>> 24).distinct().count() > 30);
            }
        }
    }

    @Test void eachPoleKeepsItsOwnWeather() {
        State cap = packet((x, z) -> z < 4 ? 0xfbff00 : 0);
        for (boolean wrap : new boolean[]{true, false}) {
            int centre = SIZE / 2 * (SIZE + 1);
            assertTrue((render(cap, SIZE, 0, Math.PI / 2, wrap)[centre] >>> 24) >= 130);
            assertEquals(0, render(cap, SIZE, 0, -Math.PI / 2, wrap)[centre]);
        }
    }

    @Test void globeCloudJoinLeavesBoundedPrecipitationOnItsOwnSide() {
        int mid = SIZE / 2 * (SIZE + 1);
        State clouds = packet((x, z) -> x < 4 ? 0xffb000 : 0);
        int[] edge = render(clouds, SIZE, Math.PI, 0, false);
        assertTrue(centralRange(edge) < 25, "meridian opacity jump " + centralRange(edge));
        assertTrue((edge[mid] >>> 24) > 10 && (edge[mid - 1] >>> 24) > 10);
        for (int phase : new int[]{RAIN, SNOW}) {
            State shower = packet((x, z) -> x < 4 ? (63 << 2) | phase : 0);
            int[] bounded = render(shower, SIZE, Math.PI, 0, false);
            assertTrue((bounded[mid] >>> 24) > 100);
            assertEquals(0, bounded[mid - 1]);
            assertTrue((render(shower, SIZE, Math.PI, 0, true)[mid - 1] >>> 24) > 0);
        }
    }

    @Test void skippedMarginsMatchTheTerrainHitMask() {
        State cover = packet((x, z) -> 0x968500);
        for (int size : new int[]{97, 128}) for (double yaw : new double[]{0, .38, -.72, Math.PI}) {
            var camera = new MapRaster.Camera(false, yaw, .63, .82, 0, 0, SIDE,
                    SIDE, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 0, MapProjection.bounded(SIDE));
            int[] pixels = new int[size * size];
            Arrays.fill(pixels, 0xff102838);
            PlanetWeatherRaster.paint(pixels, size, camera, cover);
            for (int i = 0; i < pixels.length; i++) {
                boolean hit = MapRaster.unproject(size, camera, i % size + .5, i / size + .5) != null;
                assertEquals(hit, pixels[i] != 0xff102838);
                assertEquals(255, pixels[i] >>> 24);
            }
        }
    }

    @Test void exactBorderHitsAndCubeJoinsStayCovered() {
        int size = 129;
        State sheet = packet((x, z) -> 0x725300);
        for (double[] angle : new double[][]{{-Math.PI, 0}, {0, -Math.PI / 2},
                {Math.PI / 4, 0}, {0, Math.PI / 4}, {-Math.PI / 4, Math.atan(1 / Math.sqrt(2))}}) {
            int[] pixels = render(sheet, size, angle[0], angle[1], false);
            int centre = size / 2 * (size + 1);
            for (int d : new int[]{-size, -1, 0, 1, size}) {
                int opacity = pixels[centre + d] >>> 24;
                assertTrue(opacity > 10 && opacity <= 160);
                assertTrue(Math.abs(opacity - (pixels[centre] >>> 24)) < 35);
            }
        }
    }
}
