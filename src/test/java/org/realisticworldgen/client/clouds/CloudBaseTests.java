package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CloudBaseTests {
    @Test void broadLevelCenterAndTurnedEdgesWithinPackingBounds() {
        for (int radius : new int[]{24, 48, 80, 140}) {
            double last = 0;
            for (int x = 0; x <= radius; x++) {
                double y = CloudBase.rise(x, 0, radius);
                assertTrue(y >= last && y <= 8);
                assertTrue(y - last < .25);
                last = y;
            }
            assertTrue(CloudBase.rise(.25 * radius, 0, radius) < 1);
            assertTrue(last >= 3);
            for (int layer : new int[]{4, 8, 16, 32}) {
                assertEquals(0, CloudBase.layers(0, 0, radius, layer));
                assertTrue(CloudBase.layers(radius, 0, radius, layer) * layer <= 8);
            }
        }
        assertEquals(2, CloudBase.layers(100, 0, 100, 4));
    }
}
