package org.realisticworldgen.client.clouds.style.c;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudOptionValues.CloudDetail;
import org.realisticworldgen.client.clouds.style.c.StyleCBudget.Resolution;
import org.realisticworldgen.client.clouds.style.c.StyleCBudget.Tier;

import java.util.function.IntToDoubleFunction;
import java.util.function.IntToLongFunction;
import java.util.function.ToDoubleFunction;

import static org.junit.jupiter.api.Assertions.*;

class StyleCBudgetTests {
    @Test void fourMillisecondsIsStillWithinBudget() {
        StyleCBudget budget = replay(t -> 4, false);
        assertEquals(0, budget.steps());
        assertEquals(Resolution.HALF, budget.tier().resolution());
        assertEquals(4, budget.lastMedianMs());
        assertNull(budget.fallbackReason());
    }

    @Test void slowHalfResolutionDoesNotForceAHealthyQuarterToFallback() {
        StyleCBudget budget = replay(t -> t.resolution() == Resolution.HALF ? 9 : 1, false);
        assertEquals(1, budget.steps());
        assertEquals(Resolution.QUARTER, budget.tier().resolution());
        assertEquals(1, budget.lastMedianMs());
        assertNull(budget.fallbackReason());
    }

    @Test void sustainedOverloadStillTriggersFallback() {
        StyleCBudget budget = replay(t -> 9, false);
        assertEquals(2, budget.steps());
        assertNotNull(budget.fallbackReason());
    }

    @Test void highDetailTimingsDoNotCountAgainstMedium() {
        StyleCBudget budget = replay(t -> t.airLight() ? 9 : 2, true);
        assertEquals(0, budget.steps());
        assertEquals(2, budget.lastMedianMs());
    }

    @Test void waitingForReloadCannotTurnTwoSlowQuarterDrawsIntoSessionFailure() {
        // At 60 fps the first two quarter results arrive at frames 390 and 420. The third is healthy.
        assertEquals(-1, fallbackFrame(0, 4_000, false));
    }

    @Test void hiddenDrawsDoNotVoteAndReloadDoesNotEraseRealPressure() {
        assertEquals(-1, fallbackFrame(240, 0, false));
        assertEquals(510, fallbackFrame(0, 0, true));
        assertEquals(510 + 240, fallbackFrame(240, 0, true));
        assertEquals(510, fallbackFrame(0, 4_000, true));
    }

    @Test void slowingDownDuringReadbackCannotStretchOneSecondIntoTwo() {
        // Quarter draws 270, 300, 330 took 4.2, 4.2, 1 ms across one second.
        // Later, unrelated load halves FPS and spreads their reads across two seconds.
        IntToDoubleFunction burst = frame -> frame <= 300 ? 4.2 : 1;
        assertEquals(-1, fallbackFrame(frame -> frame * 1000L / 60, burst));
        assertEquals(-1, fallbackFrame(frame -> frame <= 390 ? frame * 1000L / 60
                : 6500 + (frame - 390) * 1000L / 30, burst));
        assertEquals(-1, fallbackFrame(frame -> frame * 1000L / 60 + (frame >= 440 ? 1100 : 0), burst));
    }

    @Test void fasterReadbackStillHonoursTwoSecondsOfRealPressure() {
        // 30 fps through frame 300. The three over-budget quarter samples were a second apart.
        assertEquals(390, fallbackFrame(frame -> frame <= 300 ? frame * 1000L / 30
                : 10000 + (frame - 300) * 1000L / 120, frame -> frame <= 270 ? 4.5 : 1));
    }

    @Test void aLateResultFromTheSettlingPeriodCannotVote() {
        // At 120 fps the tier changes on frame 360. Draw 390 is 250 ms into settling,
        // but its result arrives at 510. Draw 420 is exactly at the 500 ms boundary.
        assertEquals(-1, fallbackFrame(frame -> frame * 1000L / 120,
                frame -> frame == 390 ? 8 : frame <= 510 ? 4.1 : 3.8));
        assertEquals(780, fallbackFrame(frame -> frame * 1000L / 120, frame -> 4.1));
    }

    @Test void anUnreadyWindowSuspendsTheClockWithoutLosingPendingSamples() {
        assertEquals(-1, fallbackFrame(0, 60, frame -> frame * 1000L / 60, frame -> frame <= 300 ? 4.2 : 1));
        assertEquals(570, fallbackFrame(0, 60, frame -> frame * 1000L / 60, frame -> 4.2));
    }

    @Test void oneStallBetweenDrawsCannotSupplyASecondOfPressure() {
        assertEquals(-1, fallbackFrame(frame -> frame * 1000L / 60 + (frame >= 310 ? 1100 : 0),
                frame -> frame <= 300 ? 4.2 : 1));
        assertEquals(390, fallbackFrame(frame -> frame * 200L, frame -> 4.2));
    }

    @Test void queryLossExpiresVotesOnlyAfterAWholeWindowOfMissingResults() {
        StyleCBudget budget = new StyleCBudget(true);
        Tier quarter = budget.tier();
        assertFalse(budget.readback(quarter, 5, 0));
        assertFalse(budget.readback(quarter, 5, 500));
        for (long time = 1000; time <= 2500; time += 500) budget.unavailable(quarter, time);
        assertFalse(budget.readback(quarter, 1, 3000));
        assertFalse(budget.readback(quarter, 5, 3500));
        budget.unavailable(quarter, 4000);
        assertFalse(budget.readback(quarter, 5, 4500));
        assertTrue(budget.readback(quarter, 5, 5000));
        assertNotNull(budget.fallbackReason());
    }

    @Test void signedClockWrapDoesNotCancelAccumulatedVisibleTime() {
        StyleCBudget budget = new StyleCBudget(false);
        long limit = Long.MAX_VALUE / 1_000_000L;
        budget.timeDraw(0, limit - 60, false);
        budget.timeDraw(1, limit - 10, false);
        budget.timeDraw(2, -limit + 5, false);
        budget.timeDraw(3, -limit + 25, false);
        assertEquals(70, budget.drawTimeMs());
    }

    private static int fallbackFrame(int hiddenFrames, long gapMs, boolean overloaded) {
        return fallbackFrame(hiddenFrames, frame -> frame * 1000L / 60 + (frame >= 440 ? gapMs : 0),
                frame -> overloaded || (gapMs > 0 && (frame == 270 || frame == 300)) ? 4.2 : 1);
    }

    private static int fallbackFrame(IntToLongFunction clock, IntToDoubleFunction quarter) {
        return fallbackFrame(0, clock, quarter);
    }

    private static int fallbackFrame(int hiddenFrames, IntToLongFunction clock, IntToDoubleFunction quarter) {
        return fallbackFrame(hiddenFrames, 0, clock, quarter);
    }

    private static int fallbackFrame(int hiddenFrames, int skippedFrames, IntToLongFunction clock, IntToDoubleFunction quarter) {
        StyleCBudget budget = new StyleCBudget(false);
        budget.detail(CloudDetail.HIGH);
        Tier[] ring = new Tier[4];
        double[] costs = new double[4];
        long[] issued = new long[4];
        int slot = 0;
        for (int frame = 0; frame <= 1000; frame++) {
            boolean hidden = frame >= 330 && frame < 330 + hiddenFrames;
            long now = clock.applyAsLong(frame);
            if (frame >= 310 && frame < 310 + skippedFrames) {
                budget.skippedDraw(frame, now);
                continue;
            }
            if (!budget.timeDraw(frame, now, hidden)) continue;
            Tier planned = budget.tier();
            if (ring[slot] != null) budget.readback(ring[slot], costs[slot], issued[slot]);
            issued[slot] = budget.drawTimeMs();
            if (budget.fallbackReason() != null) return frame;
            ring[slot] = planned;
            costs[slot] = hidden || planned.resolution() == Resolution.HALF ? 4.2 : quarter.applyAsDouble(frame);
            slot = (slot + 1) % ring.length;
        }
        assertEquals(Resolution.QUARTER, budget.tier().resolution());
        assertEquals(quarter.applyAsDouble(1000), budget.lastMedianMs());
        return -1;
    }

    // Match the backend's four delayed timestamp pairs at 60 fps. It plans the draw before reading the old slot.
    private static StyleCBudget replay(ToDoubleFunction<Tier> costMs, boolean lowerDetail) {
        StyleCBudget budget = new StyleCBudget(false);
        if (lowerDetail) budget.detail(CloudDetail.HIGH);
        Tier[] ring = new Tier[4];
        double[] elapsed = new double[ring.length];
        int slot = 0;
        for (int frame = 0; frame <= 900; frame++) {
            if (lowerDetail && frame == 120) budget.detail(CloudDetail.MEDIUM);
            if (!budget.sampleFrame(frame)) continue;
            Tier planned = budget.tier();
            long nowMs = frame * 1000L / 60;
            if (ring[slot] != null) budget.sample(ring[slot], elapsed[slot], nowMs);
            ring[slot] = planned;
            elapsed[slot] = costMs.applyAsDouble(planned);
            slot = (slot + 1) % ring.length;
        }
        return budget;
    }
}
