package org.realisticworldgen.client.season;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SeasonWorkTests {
    private static final class World implements SeasonRemesh.Env {
        int radius = 24, marked, checks;
        boolean loaded = true, leaves = true, grass = true;
        final Set<Long> seen = new HashSet<>();
        public int minSectionY() { return -4; }
        public int maxSectionY() { return 19; }
        public int[] viewChunks() { return new int[]{-radius, radius, -radius, radius}; }
        public boolean columnLoaded(int x, int z) { return loaded; }
        public boolean mayHaveSeasonal(int x, int y, int z) { checks++; return leaves && y == 4; }
        public boolean mayHaveGround(int x, int y, int z) { checks++; return grass && y == 4; }
        public boolean catchingUp() { return false; }
        public long gameTime() { return 0; }
        public void markDirty(int x, int y, int z) {
            marked++;
            seen.add(SeasonRemesh.pack(x, y, z));
        }
    }

    private static final SeasonClientField.Snapshot FIRST = new SeasonClientField.Snapshot(null, null);

    @Test void mixedSectionsOnlyRebuildOnceAcrossTickBoundaries() {
        var world = new World();
        var work = new SeasonRemesh(() -> world);
        work.windowChanged(null, FIRST);
        int received = world.checks, ticks = 0;
        while (work.queued() > 0 && ticks++ < 200) assertTrue(work.tick(144) <= 144);
        System.out.printf("Mixed sections: packet checks=%d marks=%d unique=%d ticks=%d%n",
                received, world.marked, world.seen.size(), ticks);
        assertEquals(49 * 49, world.seen.size());
        assertEquals(world.seen.size(), world.marked);
        assertEquals(0, work.queued());
    }

    @Test void anUnloadedLevelDropsBothKindsOfPendingWork() {
        var world = new World();
        var work = new SeasonRemesh(() -> world.loaded ? world : null);
        work.windowChanged(null, FIRST);
        world.loaded = false;
        assertEquals(0, work.tick(8));
        assertEquals(0, work.queued());
    }

    @Test void initialWorldScanStaysBoundedDuringChunkArrival() {
        var world = new World();
        var work = new SeasonRemesh(() -> world, 48);
        work.windowChanged(null, FIRST);
        work.requeueAll();
        assertEquals(0, world.checks);
        assertEquals(49 * 49, work.pendingColumns());
        int steps = 0, peak = 0;
        while ((work.pendingColumns() > 0 || work.queued() > 0) && ++steps <= 100) {
            int before = world.checks;
            assertTrue(work.tick(48) <= 48);
            peak = Math.max(peak, world.checks - before);
        }
        assertTrue(peak <= 48 * (2 * 24 + 2));
        assertEquals(49 * 49, world.seen.size());
        assertEquals(world.seen.size(), world.marked);
        assertEquals(0, work.pendingColumns() + work.queued());
        System.out.printf("Spread: packet checks=0 peak=%d marks=%d ticks=%d%n", peak, world.marked, steps);
    }

    @Test void aMixedSectionKeepsItsGroundRequestAfterLeavesAreRemoved() {
        var world = new World();
        world.radius = 1;
        var work = new SeasonRemesh(() -> world, 9);
        work.windowChanged(null, FIRST);
        assertEquals(1, work.tick(1));
        world.leaves = false;
        assertEquals(8, work.tick(8));
        assertEquals(9, world.seen.size());
        work.requeueAll();
        assertEquals(0, work.tick(10));
        assertEquals(9, world.marked);
    }

    @Test void staleColumnsAndEmptyPalettesConsumeTheScanBudget() {
        var world = new World();
        world.leaves = world.grass = false;
        var work = new SeasonRemesh(() -> world, 10);
        work.windowChanged(null, FIRST);
        assertEquals(0, work.tick(0));
        assertEquals(0, work.tick(48));
        assertEquals(49 * 49 - 10, work.pendingColumns());
        assertEquals(10 * 2 * 24, world.checks);
        world.loaded = false;
        assertEquals(0, work.tick(48));
        assertEquals(49 * 49 - 20, work.pendingColumns());
        work.forget();
        assertEquals(0, work.pendingColumns());
        assertEquals(0, work.queued());
    }

    @Test void aNewWorldCannotInheritAnOldView() {
        var world = new World();
        var work = new SeasonRemesh(() -> world, 16);
        work.windowChanged(null, FIRST);
        work.tick(2);
        world.radius = 0;
        work.windowChanged(null, FIRST);
        assertEquals(1, work.pendingColumns());
        assertEquals(0, work.queued());
        work.setPerFrame(0);
        assertEquals(0, work.pendingColumns());
        assertEquals(0, work.tick(48));
    }
}
