package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.client.clouds.GroundSnapshot.ChunkHeights.MISSING;

class GroundSnapshotTests {
    @Test void missingHalfDoesNotStarveLoadedChunksOrTheirLaterRefresh() {
        for (int radius : new int[]{8, 16, 24, 32}) {
            var cache = new GroundSnapshot.Cache();
            int side = 2 * radius + 1;
            int sweep = (side * side + 63) / 64; // at least 64 rotating slots per capture
            var first = capture(cache, radius, sweep, (x, z) -> x <= 0 ? 174 : MISSING);
            assertEquals((radius + 1) * side, first.knownChunks(), "radius " + radius);
            assertEquals(174, first.groundY(-16 * radius, 0));
            assertTrue(Double.isNaN(first.groundY(16 * radius, 0)));

            // Reverse which side is delayed. Both old heights and previous misses must be revisited.
            var next = capture(cache, radius, sweep, (x, z) -> x >= 0 ? 82 : MISSING);
            assertEquals((radius + 1) * side, next.knownChunks());
            assertEquals(82, next.groundY(16 * radius, 0));
            assertTrue(Double.isNaN(next.groundY(-16 * radius, 0)));
            assertEquals(174, first.groundY(-16 * radius, 0));
        }
    }

    private static GroundSnapshot capture(GroundSnapshot.Cache cache, int radius, int frames,
                                          GroundSnapshot.ChunkHeights source) {
        GroundSnapshot result = GroundSnapshot.EMPTY;
        for (int i = 0; i < frames; i++) {
            long before = cache.reads();
            result = cache.capture(source, .001, .001, radius);
            assertTrue(cache.reads() - before <= GroundSnapshot.Cache.CHUNKS_PER_CAPTURE);
        }
        return result;
    }

    @Test void aSingleReadStillStartsAtTheCameraAndReachesTheFarCorner() {
        var cache = new GroundSnapshot.Cache(1);
        var ground = GroundSnapshot.EMPTY;
        for (int i = 0; i < 9; i++) {
            ground = cache.capture((x, z) -> x == -2 && z == 1 ? 93 : MISSING, -.001, 0, 1);
        }
        assertEquals(9, cache.reads());
        assertEquals(93, ground.groundY(-32, 16));
        cache.clear();
        var reset = cache.capture((x, z) -> 87, -.001, 0, 1);
        assertEquals(87, reset.groundY(-.001, 0));
        assertTrue(Double.isNaN(reset.groundY(-32, 16)));
    }

    @Test void eachChunkIsReadAtMostOncePerCaptureEvenOnRetryAndResize() {
        var cache = new GroundSnapshot.Cache();
        for (int radius : new int[]{24, 4, 0, 16, 8}) {
            Set<Long> visited = new HashSet<>();
            cache.capture((x, z) -> {
                assertTrue(visited.add(((long) x << 32) | (z & 0xffffffffL)), "duplicate height scan");
                return x < 1 ? 100 : MISSING;
            }, -.001, 16, radius);
            int side = 2 * radius + 1;
            assertEquals(Math.min(side * side, GroundSnapshot.Cache.CHUNKS_PER_CAPTURE), visited.size());
        }
    }
}
