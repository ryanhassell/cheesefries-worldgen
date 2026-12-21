package org.realisticworldgen.client.season;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.season.TreeId;

import static org.junit.jupiter.api.Assertions.*;

class SectionTreeIdTests {
    private static final class Crown implements TreeId.Access {
        int reads;
        final int offset;
        Crown(int offset) { this.offset = offset; }

        @Override public boolean readable(int x, int y, int z) {
            return x >= -32 && x < 16 && y >= -32 && y < 16 && z >= -32 && z < 16;
        }
        @Override public int leafDistance(int x, int y, int z) {
            assertTrue(readable(x, y, z));
            reads++;
            if (x == -5) return -1;
            return Math.min(7, Math.abs(x - offset) + Math.abs(z + 8));
        }
        @Override public int log(int x, int y, int z) {
            assertTrue(readable(x, y, z));
            reads++;
            return x == offset && z == -8 && y >= -14 ? 1 : 0;
        }
    }

    @Test void adjacentLeavesKeepTheirIdsAndShareReads() {
        var cache = new SectionTreeIds();
        var reference = new Crown(-8);
        var blocks = new Crown(-8);
        var region = new Object();
        for (int y = -8; y < 0; y++) for (int z = -16; z < 0; z++) for (int x = -16; x < 0; x++) {
            long expected = TreeId.of(reference, x, y, z);
            assertEquals(expected, cache.of(region, blocks, x, y, z));
            assertEquals(expected, cache.of(region, blocks, x, y, z));
        }
        assertTrue(blocks.reads < reference.reads / 2);
    }

    @Test void sectionAndSnapshotChangesInvalidateTheSameLocalSlot() {
        var cache = new SectionTreeIds();
        var region = new Object();
        var first = new Crown(-8);
        var moved = new Crown(-10);
        long id = cache.of(region, first, -9, -2, -8);
        assertEquals(TreeId.of(first, 7, -2, -8), cache.of(region, first, 7, -2, -8));
        assertEquals(id, cache.of(region, first, -9, -2, -8));
        long other = cache.of(new Object(), moved, -9, -2, -8);
        assertNotEquals(id, other);
        assertEquals(TreeId.of(moved, -9, -2, -8), other);

        // The trunk is across the section edge. Never fold a neighbour onto a local slot.
        var edge = new Crown(0);
        assertEquals(TreeId.of(edge, -1, -2, -8), cache.of(new Object(), edge, -1, -2, -8));
    }
}
