package org.realisticworldgen.client.season;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.season.SeasonLocal;
import org.realisticworldgen.planet.season.SeasonWindow;
import static org.junit.jupiter.api.Assertions.*;

class SeasonWorkTests {
    private static final class World implements SeasonRemesh.Env {
        int radius = 24, marked, checks, lookups, centerX, centerZ;
        boolean catchUp;
        int residentRadius = Integer.MAX_VALUE;
        final Set<Long> retained = new HashSet<>();
        boolean loaded = true, leaves = true, grass = true;
        final Set<Long> seen = new HashSet<>();
        public int minSectionY() { return -4; }
        public int maxSectionY() { return 19; }
        public int[] viewChunks() {
            return new int[]{centerX - radius, centerX + radius, centerZ - radius, centerZ + radius};
        }
        public boolean columnLoaded(int x, int z) {
            lookups++;
            return loaded && (Math.max(Math.abs(x - centerX), Math.abs(z - centerZ)) <= residentRadius
                    || retained.contains(SeasonRemesh.pack(x, 0, z)));
        }
        public boolean mayHaveSeasonal(int x, int y, int z) { checks++; return leaves && y == 4; }
        public boolean mayHaveGround(int x, int y, int z) { checks++; return grass && y == 4; }
        public boolean catchingUp() { return catchUp; }
        public long gameTime() { return 0; }
        public void markDirty(int x, int y, int z) {
            marked++;
            seen.add(SeasonRemesh.pack(x, y, z));
        }
    }

    private static final SeasonClientField.Snapshot FIRST = new SeasonClientField.Snapshot(null, null);

    // One 64-block frost cell changes both keys. Its half-cell blend reaches 8 x 8 chunks.
    private static SeasonClientField.Snapshot field(boolean wrap, boolean frost) {
        int n = wrap ? 16 : 17;
        var cells = new SeasonLocal.Cell[n * n];
        cells[wrap ? 0 : 8 * n + 8] = new SeasonLocal.Cell(1, 1, 1, 0, 1, 0, false, frost,
                false, false, false, 0, (byte) 0, 0, 64);
        int origin = wrap ? 0 : 56;
        return new SeasonClientField.Snapshot(null, new SeasonWindow(wrap ? 1024 : 8192,
                wrap ? 16 : 128, wrap, origin, origin, n, n, 0L, cells));
    }

    private static Set<Long> square(int first, int last) {
        var expected = new HashSet<Long>();
        for (int x = first; x <= last; x++)
            for (int z = first; z <= last; z++) expected.add(SeasonRemesh.pack(x, 4, z));
        return expected;
    }

    private static void drain(World world, SeasonRemesh work) {
        for (int i = 0; i < 60 && work.pendingColumns() + work.queued() > 0; i++) {
            int before = world.lookups;
            int dirty = work.tick(48);
            assertTrue(dirty <= 48);
            // All sections here stay loaded and matched, so each dispatch costs one recheck.
            assertTrue(world.lookups - before - dirty <= 48);
        }
        assertEquals(0, work.pendingColumns() + work.queued());
    }

    private static SeasonClientField.Snapshot land(int centerX) {
        var cells = new SeasonLocal.Cell[17 * 17];
        java.util.Arrays.fill(cells, new SeasonLocal.Cell(1, 1, 1, 0, 1, 0, false, true,
                false, false, false, 0, (byte) 0, 0, 64));
        return new SeasonClientField.Snapshot(null,
                new SeasonWindow(8192, 128, false, 56 + centerX / 4, 56, 17, 17, 0L, cells));
    }

    @Test void disjointTravelServesTheDestinationImmediatelyWithoutAccumulatingMisses() {
        var world = new World();
        world.radius = 25;
        world.residentRadius = 1;
        var work = new SeasonRemesh(() -> world, 48);
        SeasonClientField.Snapshot old = null;
        for (int x : new int[]{0, 80, -80, 80, -80}) {
            world.centerX = x;
            world.lookups = world.marked = 0;
            world.seen.clear();
            var now = land(x);
            work.windowChanged(old, now);
            assertEquals(0, world.lookups);
            assertEquals(51 * 51, work.pendingColumns());
            assertEquals(9, work.tick(48));
            assertEquals(48 + 9, world.lookups);
            for (int dx = -1; dx <= 1; dx++) for (int z = -1; z <= 1; z++)
                assertTrue(world.seen.contains(SeasonRemesh.pack(x + dx, 4, z)));
            for (int i = 1; i < 20; i++) assertEquals(0, work.tick(48));
            assertEquals(1641, work.pendingColumns());
            old = now;
        }
    }

    @Test void walkingRetainsLoadedRearWorkAndDropsOnlyUnloadedOverflow() {
        var world = new World();
        world.radius = 25;
        var work = new SeasonRemesh(() -> world, 48);
        world.residentRadius = 25;
        world.retained.add(SeasonRemesh.pack(-25, 0, 0));
        work.residency(-25, 0, true); // chunk can arrive before the first field
        work.residency(-25, 1, true);
        work.residency(-25, 1, false);
        work.windowChanged(null, land(0));
        world.centerX = 1;
        work.requeueAll();
        assertEquals(0, world.lookups);
        assertEquals(51 * 51 + 1, work.pendingColumns());
        world.leaves = false; // rear work needs the original ground flag
        drain(world, work);
        assertTrue(world.seen.contains(SeasonRemesh.pack(-25, 4, 0)));
        assertFalse(world.seen.contains(SeasonRemesh.pack(-25, 4, 1)));
        assertTrue(world.seen.contains(SeasonRemesh.pack(-24, 4, 0)));
        assertEquals(50 * 51 + 1, world.marked);
        assertEquals(world.seen.size(), world.marked);
    }

    @Test void walkingAtDistance24DefersBothPacketScansAndKeepsTheExactBlend() {
        var world = new World();
        world.radius = 25;
        var work = new SeasonRemesh(() -> world, 48);
        var old = field(false, false);
        work.windowChanged(null, old);
        work.requeueAll();
        assertEquals(0, world.lookups);
        assertEquals(51 * 51, work.pendingColumns());
        drain(world, work);
        assertEquals(square(-25, 25), world.seen);
        assertEquals(2 * 51 * 51, world.lookups);

        world.centerX++;
        world.seen.clear();
        world.lookups = world.marked = world.checks = 0;
        work.windowChanged(old, field(false, true));
        assertEquals(0, world.lookups);
        assertEquals(0, world.checks);
        assertEquals(64, work.pendingColumns());
        world.leaves = false; // The ground bit must survive coalescing.
        drain(world, work);
        assertEquals(square(-2, 5), world.seen);
        assertEquals(64, world.marked);
        assertEquals(128, world.lookups);
    }

    @Test void wrappedCatchUpDefersTheFinalPassAndRechecksResidency() {
        var world = new World();
        world.centerX = world.centerZ = 32;
        world.radius = 5;
        world.catchUp = true;
        world.grass = false;
        var work = new SeasonRemesh(() -> world, 48);
        var old = field(true, false);
        var now = field(true, true);
        work.windowChanged(old, now);
        assertEquals(0, world.lookups);
        drain(world, work);
        assertEquals(square(30, 37), world.seen);
        world.seen.clear();
        world.lookups = world.marked = 0;
        work.windowChanged(now, old);
        assertEquals(2, work.pending());
        world.catchUp = false;
        assertEquals(0, work.tick(0));
        assertEquals(0, work.pending());
        assertEquals(121, work.pendingColumns());
        assertEquals(0, world.lookups);
        drain(world, work);
        assertEquals(square(27, 37), world.seen);
        assertEquals(121, world.marked);

        world.loaded = false;
        world.lookups = world.checks = 0;
        work.requeueAll();
        assertEquals(0, world.lookups);
        assertEquals(0, work.tick(48));
        assertEquals(48, world.lookups);
        assertEquals(0, world.checks);
        world.loaded = true;
        drain(world, work);
        assertEquals(121 + 73, world.marked);
    }

    @Test void adjacentBlendRangesKeepSeparateGroundAndFoliageRequestsOnReturn() {
        // Two 64-block cells touch in a four-column strip. Anthocyanin only
        // changes the foliage key, frost also changes the ground key.
        var before = new SeasonLocal.Cell[17 * 17];
        var after = new SeasonLocal.Cell[17 * 17];
        int a = 8 * 17 + 8, b = a + 1;
        before[a] = before[b] = new SeasonLocal.Cell(1, 1, 1, 0, 1, 0, false, false,
                false, false, false, 0, (byte) 0, 0, 64);
        after[a] = new SeasonLocal.Cell(1, 1, 1, 0, 1, 1, false, false,
                false, false, false, 0, (byte) 0, 0, 64);
        after[b] = new SeasonLocal.Cell(1, 1, 1, 0, 1, 0, false, true,
                false, false, false, 0, (byte) 0, 0, 64);
        var old = new SeasonClientField.Snapshot(null, new SeasonWindow(8192, 128, false, 56, 56, 17, 17, 0, before));
        var now = new SeasonClientField.Snapshot(null, new SeasonWindow(8192, 128, false, 56, 56, 17, 17, 1, after));
        var world = new World();
        var work = new SeasonRemesh(() -> world, 48);
        for (boolean leaves : new boolean[]{false, true}) {
            world.leaves = leaves;
            world.centerX = leaves ? -1 : 0;
            world.seen.clear();
            world.marked = 0;
            work.windowChanged(leaves ? now : old, leaves ? old : now);
            assertEquals(12 * 8, work.pendingColumns());
            drain(world, work);
            var expected = new HashSet<Long>();
            for (int x = leaves ? -2 : 2; x <= 9; x++)
                for (int z = -2; z <= 5; z++) expected.add(SeasonRemesh.pack(x, 4, z));
            assertEquals(expected, world.seen);
            assertEquals(expected.size(), world.marked);
            work.windowChanged(now, now);
            assertEquals(0, work.pendingColumns());
        }
    }

    @Test void immediateModeStillFiltersUnloadedColumnsAndChecksOnlyOverlaps() {
        var world = new World();
        world.loaded = false;
        var work = new SeasonRemesh(() -> world);
        work.windowChanged(field(false, false), field(false, true));
        assertEquals(64, world.lookups);
        assertEquals(0, world.checks);
        assertEquals(0, work.queued());
    }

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
