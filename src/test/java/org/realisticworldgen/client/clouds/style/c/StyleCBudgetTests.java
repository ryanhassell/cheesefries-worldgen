package org.realisticworldgen.client.clouds.style.c;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudOptionValues.CloudDetail;
import org.realisticworldgen.client.clouds.style.c.StyleCBudget.Resolution;
import org.realisticworldgen.client.clouds.style.c.StyleCBudget.Tier;

import java.util.function.ToDoubleFunction;

import static org.junit.jupiter.api.Assertions.*;

class StyleCBudgetTests {
    @Test void slowReferenceDoesNotForceAHealthyAtlasToQuarterResolution() {
        StyleCBudget budget = replay(t -> t.noiseMode() == SoftMarchReference.NOISE_ANALYTIC ? 9 : 2, false);
        assertEquals(1, budget.steps());
        assertEquals(Resolution.HALF, budget.tier().resolution());
        assertEquals(2, budget.atlasMs());
    }

    @Test void slowHalfResolutionDoesNotForceAHealthyQuarterToFallback() {
        StyleCBudget budget = replay(t -> t.resolution() == Resolution.HALF ? 9 : 1, false);
        assertEquals(2, budget.steps());
        assertEquals(Resolution.QUARTER, budget.tier().resolution());
        assertEquals(1, budget.lastMedianMs());
        assertNull(budget.fallbackReason());
    }

    @Test void sustainedOverloadStillTriggersFallback() {
        StyleCBudget budget = replay(t -> 9, false);
        assertEquals(3, budget.steps());
        assertNotNull(budget.fallbackReason());
    }

    @Test void highDetailTimingsDoNotCountAgainstMedium() {
        StyleCBudget budget = replay(t -> t.airLight() ? 9 : 2, true);
        assertEquals(0, budget.steps());
        assertEquals(2, budget.analyticMs());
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
