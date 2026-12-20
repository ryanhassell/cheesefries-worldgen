package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ShorePlacementTests {
    @Test void measuredPatchSharesTrackTheShoreRules() {
        checkField(0x5EA5E11200L, 6, .35); // shells
        checkField(0xB3AC4A0300L, 12, .55); // wrack
        checkField(0x3055E10000L, 6, .30); // mussels
    }

    private static void checkField(long salt, int scale, double target) {
        int open = 0;
        for (long seed : new long[]{5, 99, 847}) {
            for (int z = -128; z < 128; z++) for (int x = -128; x < 128; x++) {
                if (ShoreDeco.open(seed, salt, x, z, scale, target)) open++;
            }
        }
        assertEquals(target, open / (3.0 * 256 * 256), .035);
    }

    @Test void anIsolatedSeaCellCannotFallBetweenSamples() {
        for (int min : new int[]{-32, 0, 48}) {
            for (int dx : new int[]{-4, -3, 0, 1, 14, 15, 18, 19}) {
                for (int dz : new int[]{-4, -3, 0, 1, 14, 15, 18, 19}) {
                    assertTrue(ShoreDeco.hasSea(min, -min, (x, z) -> x == min + dx && z == -min + dz));
                }
            }
        }
    }

    @Test void aDryChunkChecksOnlyTheFourBlockMarginAndStopsAtFirstWater() {
        int[] reads = {0};
        assertFalse(ShoreDeco.hasSea(0, 0, (x, z) -> {
            reads[0]++;
            return x < -4 || x > 19 || z < -4 || z > 19;
        }));
        assertEquals(24 * 24, reads[0]);
        reads[0] = 0;
        assertTrue(ShoreDeco.hasSea(0, 0, (x, z) -> ++reads[0] == 1));
        assertEquals(1, reads[0]);
    }
}
