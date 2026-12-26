package org.realisticworldgen.client.clouds.style.c;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudOptionValues.CloudDetail;
import org.realisticworldgen.client.clouds.style.c.StyleCBudget.Resolution;
import org.realisticworldgen.client.clouds.style.c.StyleCBudget.Tier;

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

    private static int fallbackFrame(int hiddenFrames, long gapMs, boolean overloaded) {
        StyleCBudget budget = new StyleCBudget(false);
        budget.detail(CloudDetail.HIGH);
        Tier[] ring = new Tier[4];
        double[] costs = new double[4];
        int slot = 0;
        for (int frame = 0; frame <= 1000; frame++) {
            boolean hidden = frame >= 330 && frame < 330 + hiddenFrames;
            long now = frame * 1000L / 60 + (frame >= 440 ? gapMs : 0);
            if (!budget.timeDraw(frame, now, hidden)) continue;
            Tier planned = budget.tier();
            if (ring[slot] != null) budget.readback(ring[slot], costs[slot]);
            if (budget.fallbackReason() != null) return frame;
            ring[slot] = planned;
            boolean slow = overloaded || hidden || planned.resolution() == Resolution.HALF
                    || (gapMs > 0 && (frame == 270 || frame == 300));
            costs[slot] = slow ? 4.2 : 1;
            slot = (slot + 1) % ring.length;
        }
        assertEquals(Resolution.QUARTER, budget.tier().resolution());
        assertEquals(1, budget.lastMedianMs());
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
