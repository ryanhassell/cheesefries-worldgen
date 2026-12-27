package org.realisticworldgen.client.clouds.style.a;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.PackedFace;
import org.realisticworldgen.client.clouds.gpu.PackedTile;

import java.lang.management.ManagementFactory;

import static org.junit.jupiter.api.Assertions.*;

class LiveHandOverIndexTests {
    private static PackedTile tile(int origin, PackedFace.Builder faces) {
        return new PackedTile(1, PackedTile.Faces.of(faces.pack()), null, origin, 0, 0, 1, 1, 1);
    }

    @Test void shiftedDuplicatesMatchOncePerIncomingFaceAndOldGhostsNeverReturn() {
        var old = new PackedFace.Builder();
        old.add(0, 0, 0, 2, false, 0, 0); // falls outside after shifting
        old.add(2, 0, 0, 2, false, 2, 0x111111);
        old.add(2, 0, 0, 2, false, 4, 0x222222);
        old.add(2, 0, 0, 2, true, 0, 0x444444);
        old.add(2, 0, 0, 4, false, 0, 0x555555);
        var now = new PackedFace.Builder();
        now.add(7, 0, 0, 2, false, 0, 0);
        now.add(1, 0, 0, 2, false, 5, 0x232323);
        now.add(1, 0, 0, 2, false, 3, 0x242424);
        var result = LiveHandOver.diff(tile(0, old), null, tile(1, now));
        assertNotNull(result);
        assertEquals(2, result.kept());
        assertEquals(1, result.added());
        assertEquals(2, result.removed());
        assertEquals(1, result.dropped());
        assertEquals(3, result.colourSum());
        assertEquals(1, result.thinMax());
        var expected = new PackedFace.Builder();
        expected.add(1, 0, 0, 2, false, 5, 0x232323);
        expected.add(1, 0, 0, 2, false, 3, 0x242424);
        expected.add(7, 0, 0, 2, false, 0, 0);
        expected.add(1, 0, 0, 2, true, 0, 0x444444);
        expected.add(1, 0, 0, 4, false, 0, 0x555555);
        assertArrayEquals(expected.pack().bytes(), result.tile().body().bytes());
        var next = LiveHandOver.diff(result.tile(), result.groups(), tile(1, new PackedFace.Builder()));
        assertEquals(3, next.removed());
        assertEquals(3, next.tile().body().faces());
    }

    @Test void busyTileDoesNotBuildTwoFullFaceTables() {
        if (!(ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean bean)
                || !bean.isThreadAllocatedMemorySupported() || !bean.isThreadAllocatedMemoryEnabled()) return;
        int count = 8192;
        var a = new PackedFace.Builder();
        var b = new PackedFace.Builder();
        for (int i = 0; i < count; i++) {
            a.add(i % 128, 1, i / 128, 0, false, 0, 0);
            b.add(i % 128, 1, i / 128, 0, false, 0, 0x111111);
        }
        var old = tile(0, a);
        var now = tile(0, b);
        for (int i = 0; i < 4; i++) assertEquals(count, LiveHandOver.diff(old, null, now).kept());
        long start = bean.getCurrentThreadAllocatedBytes();
        var result = LiveHandOver.diff(old, null, now);
        long used = bean.getCurrentThreadAllocatedBytes() - start;
        assertEquals(count, result.kept());
        // Power-of-two fixture, no ghosts. Includes the full eight-byte output per face.
        assertTrue(used <= 36L * count, "bytes allocated for one hand-over: " + used);
    }
}
