package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DaylightFaceTests {
    private static double[] face(boolean b, int direction, double lift, double key) {
        double[] ambient = {.84, .84, .84};
        double[] bottom = {.84 + .18 * lift, .84 + .19 * lift, .84 + .20 * lift};
        var env = new FaceLightTerms.Env(b, new double[]{key, key, key}, ambient, ambient,
                bottom, new double[3], 0);
        return FaceLightTerms.lit(0xffff00, direction, 0, env, new double[]{0, 1, 0}, 0);
    }

    @Test void sunlitTopsHaveHeadroomWithoutAffectingTheUnliftedPalette() {
        assertEquals(1, face(false, 1, 0, 1)[0]);
        double low = face(false, 1, 1, .8)[0];
        double high = face(false, 1, 1, 1)[0];
        assertTrue(.84 < low && low < high && high < 1);
        assertEquals((1 + high) / 2, face(false, 1, .5, 1)[0], 1e-9);
    }

    @Test void onlySunlitSidesHaveTheCoolerTint() {
        double[] side = face(false, 2, 1, 0);
        assertTrue(side[0] < side[1] && side[1] < side[2]);
        assertArrayEquals(new double[]{.84, .84, .84}, face(false, 2, 0, 0), 1e-12);
    }

    @Test void leaveUndersideAndVoxelPaletteIntact() {
        assertArrayEquals(new double[]{.93, .935, .94}, face(false, 0, .5, 1), 1e-12);
        assertArrayEquals(new double[]{1, 1, 1}, face(true, 1, 1, 1), 1e-12);
        assertArrayEquals(new double[]{.84, .84, .84}, face(true, 4, 1, 0), 1e-12);
    }
}
