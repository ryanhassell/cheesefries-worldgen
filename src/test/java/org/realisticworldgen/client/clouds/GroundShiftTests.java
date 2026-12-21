package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.client.clouds.GroundSnapshot.ChunkHeights.MISSING;

class GroundShiftTests {
    @Test void crossingZeroKeepsOverlappingWorldHeightsAndRotatingReadOrder() {
        var cache = new GroundSnapshot.Cache(3);
        var first = cache.capture((x, z) -> 100 + 10 * x + z, -.01, 0, 1);
        var calls = new ArrayList<String>();
        var east = cache.capture((x, z) -> {
            calls.add(x + "," + z);
            return 200 + 10 * x + z;
        }, .01, 0, 1);
        assertEquals(List.of("0,0", "0,-1", "1,0"), calls);
        assertEquals(5, east.knownChunks());
        assertEquals(90, east.groundY(-.01, 0));
        assertEquals(89, east.groundY(-.01, -.01));
        assertEquals(200, east.groundY(.01, 0));
        assertEquals(210, east.groundY(16, 0));
        assertTrue(Double.isNaN(east.groundY(-32, 0)));
        assertEquals(80, first.groundY(-32, 0));
        assertTrue(Double.isNaN(first.groundY(.01, 0)));
    }

    @Test void resizedWindowForgetsEvictedEdgesAndResetsBetweenLevels() {
        var cache = new GroundSnapshot.Cache(3);
        var first = cache.capture((x, z) -> 130, 0, 0, 1);
        cache.capture((x, z) -> 180, 0, 0, 0);
        var bigger = cache.capture((x, z) -> MISSING, 0, 0, 2);
        assertEquals(0, bigger.knownChunks());
        assertEquals(130, first.groundY(-16, 0));
        cache.capture((x, z) -> 201, 0, 0, 2);
        cache.clear();
        assertEquals(0, cache.capture((x, z) -> MISSING, 0, 0, 2).knownChunks());
    }

    @Test void partialDiagonalOverlapDoesNotReviveDroppedRowsOrRetainFailedReads() {
        var cache = new GroundSnapshot.Cache(2);
        for (int i = 0; i < 9; i++) cache.capture((x, z) -> 100 + 10 * x + z, 0, 0, 1);
        var next = cache.capture((x, z) -> MISSING, -16, 16, 1);
        for (int x = -2; x <= 0; x++) {
            for (int z = 0; z <= 2; z++) {
                double y = next.groundY(16 * x, 16 * z);
                if (x == -2 || z == 2) assertTrue(Double.isNaN(y));
                else if (!Double.isNaN(y)) assertEquals(100 + 10 * x + z, y);
            }
        }
        assertTrue(next.knownChunks() >= 3);
        var far = cache.capture((x, z) -> { throw new IllegalStateException(); }, 8192, -8192, 1);
        assertEquals(0, far.knownChunks());
        assertEquals(2, cache.clamped());
    }
}
