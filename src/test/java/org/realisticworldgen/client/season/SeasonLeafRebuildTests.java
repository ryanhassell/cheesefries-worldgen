package org.realisticworldgen.client.season;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SeasonLeafRebuildTests {
    private static final SeasonClientField.Snapshot FIRST = new SeasonClientField.Snapshot(null, null);

    private static final class Canopy implements SeasonRemesh.Env {
        boolean colours;
        final List<Integer> marks = new ArrayList<>();
        public int minSectionY() { return 3; }
        public int maxSectionY() { return 5; }
        public int[] viewChunks() { return new int[]{-1, -1, 2, 2}; }
        public boolean columnLoaded(int x, int z) { return true; }
        public boolean mayHaveGround(int x, int y, int z) { return y == 3; }
        public boolean mayHaveSeasonal(int x, int y, int z) { return y >= 4; }
        public boolean mayHaveActiveSeasonal(int x, int y, int z) {
            return y == 4 || (y == 5 && colours); // flowers below a leaf-only section
        }
        public void markDirty(int x, int y, int z) { marks.add(y); }
        public boolean catchingUp() { return false; }
        public long gameTime() { return 100; }
    }

    @Test void ordinaryRefreshKeepsGroundAndFlowersWithLeafColoursOff() {
        var canopy = new Canopy();
        var work = new SeasonRemesh(() -> canopy, 48);
        work.windowChanged(null, FIRST);
        assertEquals(2, work.tick(48));
        assertEquals(List.of(3, 4), canopy.marks);
        canopy.colours = true;
        canopy.marks.clear();
        work.windowChanged(null, FIRST);
        assertEquals(3, work.tick(48));
        assertEquals(List.of(3, 4, 5), canopy.marks);
    }

    @Test void turningOffStillClearsBakedLeavesAfterDeferredScanAndDispatch() {
        var canopy = new Canopy();
        var work = new SeasonRemesh(() -> canopy, 1);
        work.windowChanged(null, FIRST);
        work.requeueAll();
        assertEquals(1, work.pendingColumns());
        assertEquals(1, work.tick(1));
        assertTrue(work.isQueued(-1, 5, 2));
        assertEquals(2, work.tick(2));
        assertEquals(List.of(3, 4, 5), canopy.marks);
    }
}
