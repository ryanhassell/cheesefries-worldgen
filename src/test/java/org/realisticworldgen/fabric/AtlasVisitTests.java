package org.realisticworldgen.fabric;

import java.util.BitSet;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtlasService.Visit;

import static org.junit.jupiter.api.Assertions.*;

class AtlasVisitTests {
    private static final String OVERWORLD = "minecraft:overworld";
    // Original 7x7 footprint masks in NW, NE, SW, SE order, including the old tie breaks.
    private static final long[] ORIGINAL = {0xf3e7efdf08L, 0x1e3efcf9f18L, 0x31f3e7ef8f00L, 0x21f7efcf9e00L};

    private static Visit at(Visit last, int x, int z, int tick) {
        return Visit.at(last, OVERWORLD, x, z, false, false, tick);
    }

    private static BitSet minus(BitSet set, BitSet removed) {
        var result = (BitSet) set.clone();
        result.andNot(removed);
        return result;
    }

    private static Visit finish(Visit visit, int tick) {
        for (int pass = 0; pass < 5 && !visit.pending().isEmpty(); pass++) {
            var batch = visit.batch();
            visit = visit.recorded(batch, batch, new BitSet(), tick);
        }
        assertTrue(visit.pending().isEmpty());
        return visit;
    }

    private static BitSet original(int quadrant) {
        var expected = new BitSet();
        for (int i = 0; i < 49; i++) {
            if ((ORIGINAL[quadrant] & (1L << i)) != 0) expected.set(Visit.index(i % 7 - 3, i / 7 - 3));
        }
        return expected;
    }

    // Check chunk centres against the quadrant centre in blocks, independently of the rank table.
    private static void assertNearest(BitSet batch, BitSet candidates, int x, int z) {
        int furthest = 0, nearestExcluded = Integer.MAX_VALUE;
        for (int i = candidates.nextSetBit(0); i >= 0; i = candidates.nextSetBit(i + 1)) {
            int dx = (i % 13 - 6) * 16 + 8 - x, dz = (i / 13 - 6) * 16 + 8 - z;
            int distance = dx * dx + dz * dz;
            if (batch.get(i)) furthest = Math.max(furthest, distance);
            else nearestExcluded = Math.min(nearestExcluded, distance);
        }
        assertTrue(minus(batch, candidates).isEmpty());
        assertTrue(furthest <= nearestExcluded);
    }

    @Test void eachQuadrantKeepsItsOriginal27AndFinishesTheNearest135InFivePasses() {
        assertEquals(6, Visit.RADIUS);
        assertEquals(13, Visit.WIDTH);
        assertEquals(135, Visit.COUNT);
        assertEquals(27, Visit.BATCH);
        assertEquals(20, Visit.RETRY_TICKS);
        for (int i = 0; i < 169; i++) assertEquals(i, Visit.index(i % 13 - 6, i / 13 - 6));

        for (int x : new int[]{4, 12}) for (int z : new int[]{4, 12}) {
            var visit = at(null, x, z, 0);
            var area = visit.pending();
            assertEquals(135, area.cardinality());
            assertEquals(area, at(null, x - 16, z - 16, 0).pending());
            assertSame(visit, at(visit, x - 4, z + 3, 1));
            assertEquals(original(x / 8 + 2 * (z / 8)), visit.batch());
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++)
                assertTrue(visit.batch().get(Visit.index(dx, dz)));

            var remaining = new BitSet();
            remaining.set(0, 169);
            for (int pass = 0; pass < 5; pass++) {
                var batch = visit.batch();
                assertEquals(27, batch.cardinality());
                assertNearest(batch, remaining, x, z);
                remaining.andNot(batch);
                visit = visit.recorded(batch, batch, new BitSet(), pass);
                assertEquals(27 * (pass + 1), visit.sampled().cardinality());
                assertEquals(minus(area, visit.sampled()), visit.pending());
            }
            assertEquals(area, visit.sampled());
            assertTrue(visit.batch().isEmpty());
            assertSame(visit, at(visit, x, z, 350));
        }
    }

    @Test void movementAcrossNegativeAndPositiveHalfChunksOnlyRequestsNewGround() {
        var previous = finish(at(null, -1, -1, 0), 0);
        for (int x = -65; x <= 64; x++) for (int z = -65; z <= 64; z += 4) {
            var moved = at(previous, x, z, 1);
            int cx = Math.floorDiv(x, 16), cz = Math.floorDiv(z, 16);
            assertEquals(cx, moved.x());
            assertEquals(cz, moved.z());
            assertEquals(Math.floorMod(x, 16) / 8 + 2 * (Math.floorMod(z, 16) / 8), moved.quadrant());
            var retained = new BitSet();
            for (int dz = -6; dz <= 6; dz++) for (int dx = -6; dx <= 6; dx++) {
                int oldX = cx + dx + 1, oldZ = cz + dz + 1;
                if (Math.abs(oldX) <= 6 && Math.abs(oldZ) <= 6 && previous.sampled().get(Visit.index(oldX, oldZ)))
                    retained.set(Visit.index(dx, dz));
            }
            assertEquals(retained, moved.sampled());
            assertEquals(minus(at(null, x, z, 1).pending(), retained), moved.pending());
        }
        var step = finish(at(previous, -9, -9, 1), 1);
        assertTrue(at(step, -8, -8, 2).pending().isEmpty());
        assertEquals(at(null, 12000, -32000, 2), at(previous, 12000, -32000, 2));
    }

    @Test void rejectedSubmissionDoesNotConsumeAnyPartOfTheProposedBatch() {
        var start = at(null, -1, -1, 0);
        var proposal = start.batch();
        // On rejection the caller withholds recorded(). Even a long stall must leave this batch next.
        assertSame(start, at(start, -1, -1, 120));
        assertEquals(original(3), start.batch());
        assertEquals(135, start.pending().cardinality());
        var accepted = start.recorded(proposal, proposal, new BitSet(), 121);
        assertEquals(108, accepted.pending().cardinality());
        assertFalse(accepted.batch().intersects(proposal));
        assertTrue(start.sampled().isEmpty());
        assertEquals(135, start.pending().cardinality());
    }

    @Test void onlyLoadingChunksRetryUntilMovementReopensHiddenOnes() {
        var start = at(null, -1, -1, 100);
        var batch = start.batch();
        var missing = new BitSet();
        missing.set(Visit.index(0, 3));
        missing.set(Visit.index(1, -1));
        var successes = minus(batch, missing);
        successes.clear(Visit.index(0, 0)); // Too high or outside the seam.
        var partial = start.recorded(batch, successes, missing, 100);
        var moved = at(partial, 0, -1, 101);
        assertTrue(moved.pending().get(Visit.index(-1, 0)));
        assertTrue(moved.pending().get(Visit.index(0, -1)));
        assertFalse(moved.pending().get(Visit.index(-1, 1)));

        var done = finish(partial, 104);
        assertEquals(132, done.sampled().cardinality());
        assertEquals(missing, done.missing());
        assertSame(done, at(done, -1, -1, 123));
        var retry = at(done, -1, -1, 124);
        assertEquals(missing, retry.batch());
        assertTrue(retry.missing().isEmpty());
        var loaded = retry.recorded(retry.batch(), missing, new BitSet(), 124);
        assertEquals(134, loaded.sampled().cardinality());
        assertFalse(loaded.sampled().get(Visit.index(0, 0)));
        assertSame(loaded, at(loaded, -8, -8, 350));
        assertTrue(at(loaded, -9, -8, 351).pending().get(Visit.index(0, 0)));
    }

    @Test void forceDimensionOrWaterChangeStartsOverEvenWithPartialProgress() {
        var start = at(null, -1, -1, 100);
        var missing = new BitSet();
        missing.set(Visit.index(0, 0));
        var partial = start.recorded(start.batch(), minus(start.batch(), missing), missing, 100);
        for (var previous : new Visit[]{partial, finish(start, 100)}) {
            assertEquals(start, Visit.at(previous, OVERWORLD, -1, -1, false, true, 102));
            assertEquals(Visit.at(null, "example:other", -1, -1, false, false, 102),
                Visit.at(previous, "example:other", -1, -1, false, false, 102));
            assertEquals(Visit.at(null, OVERWORLD, -1, -1, true, false, 102),
                Visit.at(previous, OVERWORLD, -1, -1, true, false, 102));
        }
    }

    @Test void delayedFailureRetriesExactlyItsLiveCellsAfterTheSweep() {
        var first = at(null, 8, 8, 100);
        var batch = first.batch();
        var receipt = new Visit.Receipt();
        var unavailable = new BitSet();
        unavailable.set(Visit.index(1, 0));
        var captured = minus(batch, unavailable);
        captured.clear(Visit.index(0, 0)); // Hidden at capture, never eligible for this retry.
        var accepted = first.recorded(batch, captured, unavailable, 100, receipt);
        var early = accepted.failed(receipt);
        assertEquals(accepted.batch(), early.batch());
        assertFalse(early.batch().intersects(batch));
        var later = finish(accepted, 120);
        var failed = later.failed(receipt);
        assertEquals(133, later.sampled().cardinality());
        assertEquals(minus(later.sampled(), captured), failed.sampled());
        assertTrue(failed.pending().isEmpty());
        assertSame(failed, at(failed, 8, 8, 139));
        var retry = at(failed, 8, 8, 140);
        var eligible = (BitSet) captured.clone();
        eligible.or(unavailable);
        assertEquals(eligible, retry.batch());
        assertEquals(retry.batch(), at(finish(early, 120), 8, 8, 140).batch());
        var done = finish(retry, 140);
        assertEquals(134, done.sampled().cardinality());
        assertSame(done, done.failed(receipt));
        assertSame(done, at(done, 8, 8, 200));
    }

    @Test void failedBatchFollowsRetainedOffsetsWithoutReopeningANewerVisit() {
        var start = at(null, 8, 8, 0);
        var receipt = new Visit.Receipt();
        var batch = start.batch();
        var accepted = start.recorded(batch, batch, new BitSet(), 0, receipt);
        var newer = finish(Visit.at(accepted, OVERWORLD, 8, 8, false, true, 5), 25);
        assertSame(newer, newer.failed(receipt));
        var moved = finish(at(accepted, 8 + 6 * 16, 8, 5), 25);
        var failed = moved.failed(receipt);
        var inside = at(null, 8 + 6 * 16, 8, 5).pending();
        var expected = new BitSet();
        for (int i = batch.nextSetBit(0); i >= 0; i = batch.nextSetBit(i + 1)) {
            int dx = i % 13 - 12, dz = i / 13 - 6;
            if (dx < -6) continue;
            int movedIndex = Visit.index(dx, dz);
            assertFalse(failed.sampled().get(movedIndex));
            if (inside.get(movedIndex)) expected.set(movedIndex);
        }
        assertFalse(expected.isEmpty());
        assertEquals(expected, at(failed, 8 + 6 * 16, 8, 45).batch());
        var away = at(accepted, 512, 8, 15);
        var returned = finish(at(away, 8, 8, 20), 40);
        assertSame(returned, returned.failed(receipt));
    }

    @Test void missingCentreCannotStarveOuterChunksEvenOnSlowPassesAcrossTickWrap() {
        int tick = Integer.MAX_VALUE - 10;
        var visit = at(null, 0, 0, tick);
        var area = visit.pending();
        for (int round = 0; round < 2; round++) {
            var seen = new BitSet();
            for (int pass = 0; pass < 5; pass++) {
                assertSame(visit, at(visit, 0, 0, tick));
                var batch = visit.batch();
                assertEquals(27, batch.cardinality());
                assertFalse(seen.intersects(batch));
                seen.or(batch);
                visit = visit.recorded(batch, new BitSet(), batch, tick);
                if (round == 1 && pass < 4) tick += 40;
            }
            assertEquals(area, seen);
            assertEquals(area, visit.missing());
            assertTrue(visit.pending().isEmpty());
            assertSame(visit, at(visit, 0, 0, tick + 19));
            tick += 20;
            visit = at(visit, 0, 0, tick);
            assertEquals(area, visit.pending());
            assertTrue(visit.missing().isEmpty());
        }
        var recovered = finish(visit, tick);
        assertEquals(area, recovered.sampled());
        assertSame(recovered, at(recovered, 0, 0, tick + 500));
    }
}
