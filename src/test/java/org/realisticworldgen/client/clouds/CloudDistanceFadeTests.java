package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CloudDistanceFadeTests {
    @Test void reversingTheSliderUsesTheCurrentEdgeEvenWhenTheClockStops() {
        double saved = CloudDistanceFade.fadeEnd();
        try {
            CloudDistanceFade.setRenderDistance(6);
            for (int i = 0; i < 10; i++) CloudDistanceFade.advanceRenderDistance(32, 8_333_333);
            double edge = CloudDistanceFade.fadeEnd();
            assertTrue(edge > 192 && edge < 224);
            CloudDistanceFade.advanceRenderDistance(2, 0);
            assertEquals(edge, CloudDistanceFade.fadeEnd());
            CloudDistanceFade.advanceRenderDistance(2, 1_000_000_000);
            assertEquals(edge / (1 + 1.0 / 64), CloudDistanceFade.fadeEnd());
        } finally {
            CloudDistanceFade.set(saved);
        }
    }

    @Test void distanceChangesAndReversalsKeepTheCullAndOpacityTogether() {
        double saved = CloudDistanceFade.fadeEnd();
        try {
            CloudDistanceFade.set(0);
            CloudDistanceFade.advanceRenderDistance(6, 0);
            assertEquals(192, CloudDistanceFade.fadeEnd());
            // The old instantaneous 6 -> 32 change made every point between 192 and 768 fully visible at once.
            assertEquals(0, CloudDistanceFade.opacity(384, CloudDistanceFade.fadeEnd()));
            for (int target : new int[]{32, 6, 2, 16}) {
                double end = CloudDistanceFade.fadeEnd(target);
                for (int frame = 0; frame < 160 && CloudDistanceFade.fadeEnd() != end; frame++) {
                    double previous = CloudDistanceFade.fadeEnd();
                    CloudDistanceFade.advanceRenderDistance(target, frame % 9 == 0 ? 1_000_000_000L : 16_666_667L);
                    double current = CloudDistanceFade.fadeEnd();
                    assertTrue(Math.abs(end - current) < Math.abs(end - previous));
                    assertEquals(current, CloudDistanceFade.capRange(4096));
                    assertTrue(CloudDistanceFade.beyond(current, 0, current + 1, 1));
                    assertFalse(CloudDistanceFade.cellBeyond(current, 1));
                    for (int x = 0; x <= 1024; x++) {
                        double change = CloudDistanceFade.opacity(x, current) - CloudDistanceFade.opacity(x, previous);
                        assertTrue(Math.abs(change) <= 6.0 / 64);
                    }
                }
                assertEquals(end, CloudDistanceFade.fadeEnd());
            }
        } finally {
            CloudDistanceFade.set(saved);
        }
    }
}
