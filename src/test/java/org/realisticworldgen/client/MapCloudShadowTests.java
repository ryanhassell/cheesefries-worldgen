package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.fabric.AtmosphereMapPackets.State;
import static org.realisticworldgen.fabric.AtmosphereMapPackets.RAIN;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class MapCloudShadowTests {
    private static final int SIZE = 256, SIDE = 16384;

    private static int[] paint(int dx, int dz, int span, int wet, int background) {
        var view = new MapRaster.Camera(true, 0, 0, 1, dx * SIDE / SIZE, dz * SIDE / SIZE, SIDE,
                SIDE, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4, MapProjection.wrapped(SIDE));
        byte[] data = new byte[32 * 32 * 3];
        for (int i = 0; i < data.length; i += 3) {
            data[i] = 110;
            data[i + 2] = (byte) (wet << 2 | RAIN);
        }
        var storm = new State(1, "test", 0, 0, 0, 0, span, 32, data, new byte[0], new byte[0]);
        int[] pixels = new int[SIZE * SIZE];
        Arrays.fill(pixels, background);
        PlanetWeatherRaster.paint(pixels, SIZE, view, storm);
        return pixels;
    }

    @Test void wrappedLightingFollowsTheSheetAcrossBothEdges() {
        int[] first = paint(0, 0, SIDE, 0, 0);
        int[] pan = paint(7, 9, SIDE, 0, 0);
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++)
            assertEquals(first[(y + 9) % SIZE * SIZE + (x + 7) % SIZE], pan[y * SIZE + x]);
    }

    @Test void noShadowOutsidePartialCoverage() {
        int[] image = paint(0, 0, SIDE / 2, 0, 0);
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++)
            assertEquals(x >= 64 && x < 192 && y >= 64 && y < 192, image[y * SIZE + x] != 0);
    }

    @Test void fallingCloudEdgesDarkenSnowWithoutCoveringTheWholeDeck() {
        // A single wire step disables the shadow but its radar opacity
        // rounds to zero. Both renders have the same cloud field.
        int[] dry = paint(0, 0, SIDE, 0, 0xffd9dee9);
        int[] control = paint(0, 0, SIDE, 1, 0xffd9dee9);
        int shaded = 0, unchanged = 0;
        for (int i = 0; i < dry.length; i++) {
            int delta = (control[i] >> 8 & 255) - (dry[i] >> 8 & 255);
            if (delta >= 10) shaded++;
            if (delta == 0) unchanged++;
        }
        assertTrue(shaded > dry.length / 50, shaded + " shaded, " + unchanged + " unchanged");
        assertTrue(unchanged > dry.length / 3, shaded + " shaded, " + unchanged + " unchanged");
    }
}
