package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.RiverFlowLaw.SpeedClass;

import static org.junit.jupiter.api.Assertions.*;

class RiverMeshCostTests {
    private static final SpeedClass[] CLASSES = SpeedClass.values();

    // Original all-boundaries dither, including its strict comparison at a tie.
    private static int reference(double speed, int x, int z) {
        if (!(speed >= 0)) return 0;
        int cls = 0;
        double h = RiverWaterLook.hash01(x, z);
        for (int i = 1; i < CLASSES.length; i++) {
            double b = CLASSES[i].min;
            if (h < RiverWaterLook.smoothstep(b * (1 - RiverWaterLook.BAND),
                    b * (1 + RiverWaterLook.BAND), speed)) cls = i;
        }
        return cls;
    }

    @Test void allDitherBandsKeepTheirSpritesAndDoNotOverlap() {
        double last = 0;
        for (int i = 1; i < CLASSES.length; i++) {
            double b = CLASSES[i].min;
            double lo = b * (1 - RiverWaterLook.BAND), hi = b * (1 + RiverWaterLook.BAND);
            assertTrue(lo > last, "single transition requires disjoint bands");
            last = hi;
            for (double edge : new double[]{lo, b, hi}) {
                for (double v : new double[]{Math.nextDown(edge), edge, Math.nextUp(edge)}) {
                    for (int x = -32; x <= 32; x++)
                        assertEquals(reference(v, x, -x), RiverWaterLook.cellClass(v, x, -x));
                }
            }
        }
        for (int i = -2; i <= 8192; i++) {
            double speed = i / 32768.0;
            assertEquals(reference(speed, i, i - 4000), RiverWaterLook.cellClass(speed, i, i - 4000));
        }
        for (double v : new double[]{Double.NEGATIVE_INFINITY, -0.0, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertEquals(reference(v, 0, 0), RiverWaterLook.cellClass(v, 0, 0));
            if (!Double.isFinite(v)) assertEquals(-1, RiverWaterLook.classFor(new int[]{63, 64}, 63, v, 0, 0));
        }
    }
}
