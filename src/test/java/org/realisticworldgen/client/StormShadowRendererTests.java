package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StormShadowRendererTests {
    @Test void firstFrameAndResetNeverWaitForTheClockToWrap() {
        for (long time : new long[]{0, 1, 12_000, 528_000, Long.MAX_VALUE}) {
            assertTrue(StormShadowRenderer.due(Long.MIN_VALUE, time));
        }
        assertTrue(StormShadowRenderer.due(200, 199));
    }

    @Test void rebuildsEveryFiveTicksAfterAnEligibleFrame() {
        for (long time = 420; time < 425; time++) assertFalse(StormShadowRenderer.due(420, time));
        assertTrue(StormShadowRenderer.due(420, 425));
        assertTrue(StormShadowRenderer.due(420, 900));
    }
}
