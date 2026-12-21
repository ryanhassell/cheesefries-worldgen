package org.realisticworldgen.client.season;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.season.TreeId;
import static org.junit.jupiter.api.Assertions.*;

class SectionTrunkTests {
    private static final class Crown implements TreeId.Access {
        final int minX;
        final boolean split;
        int logReads;
        Crown(int minX, boolean split) { this.minX = minX; this.split = split; }

        @Override public boolean readable(int x, int y, int z) {
            return x >= minX && x < minX + 48 && y >= -16 && y < 32 && z >= -16 && z < 32;
        }
        @Override public int leafDistance(int x, int y, int z) {
            assertTrue(readable(x, y, z));
            if (y != 6 || x == 0 && z == 0) return 0;
            return Math.min(7, Math.abs(x) + Math.abs(z));
        }
        @Override public int log(int x, int y, int z) {
            assertTrue(readable(x, y, z));
            logReads++;
            if (z != 0 || y > 6 || y < -13) return 0;
            return x == (split ? y - 6 : 0) ? 1 : 0;
        }
    }

    @Test void extentAndSnapshotChangesInvalidateEvenWhenTheFirstLogIsUnchanged() {
        var ids = new SectionTreeIds();
        var region = new Object();
        var west = new Crown(-32, true);
        var east = new Crown(-16, true);
        long left = TreeId.of(west, -1, 6, 0);
        long right = TreeId.of(east, 1, 6, 0);
        assertNotEquals(left, right);
        assertEquals(left, ids.of(region, west, -1, 6, 0));
        int reads = west.logReads;
        assertEquals(left, ids.of(region, west, -2, 6, 0));
        assertTrue(west.logReads - reads <= 6);
        assertEquals(right, ids.of(region, east, 1, 6, 0));
        var fresh = new Crown(-16, false);
        assertNotEquals(right, TreeId.of(fresh, 2, 6, 0));
        assertEquals(TreeId.of(fresh, 2, 6, 0), ids.of(new Object(), fresh, 2, 6, 0));
    }
}
