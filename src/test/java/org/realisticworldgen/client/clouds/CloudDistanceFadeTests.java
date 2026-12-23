package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.gpu.CloudWorker;
import org.realisticworldgen.client.clouds.source.DebugSkySource;
import org.realisticworldgen.client.clouds.style.a.StyleABackend;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class CloudDistanceFadeTests {
    @Test void eachCloudDistanceStepMovesTheEdgeByOneChunk() {
        assertEquals(32, CloudDistanceFade.cloudEnd(Integer.MIN_VALUE));
        for (int chunks = 2; chunks <= 128; chunks++) {
            assertEquals(chunks * 16, CloudDistanceFade.cloudEnd(chunks));
        }
        assertEquals(2048, CloudDistanceFade.cloudEnd(Integer.MAX_VALUE));
    }

    @Test void pausedMeshWorkerReplansForDistantTilesWithoutRestartingEveryFrame() {
        double saved = CloudDistanceFade.fadeEnd();
        var sky = new DebugSkySource(DebugSkySource.Mode.FROZEN, 200, 0, 0, () -> 0);
        try (var worker = new CloudWorker<Long>(CloudWorker.Job::key, Runnable::run)) {
            CloudDistanceFade.set(0);
            CloudDistanceFade.advanceCloudDistance(16, 0);
            assertEquals(3, plan(worker, sky).length, "only the tile under the eye in each layer");
            CloudDistanceFade.advanceCloudDistance(128, 16_666_667);
            assertFalse(worker.due(0, 384, 384), "the first four blocks should not restart the worker");

            int cycles = 0;
            long[] tiles = null;
            for (int i = 0; i < 150 && CloudDistanceFade.fadeEnd() < 2048; i++) {
                CloudDistanceFade.advanceCloudDistance(128, 16_666_667);
                if (worker.due(0, 384, 384)) {
                    tiles = plan(worker, sky);
                    cycles++;
                }
            }
            assertEquals(2048, CloudDistanceFade.fadeEnd());
            assertTrue(cycles > 1 && cycles <= 20, "replans across 1792 blocks: " + cycles);
            assertNotNull(tiles);
            // With the camera at the centre of tile zero, tile three starts 1920 blocks away.
            long far = SkyTileGrid.id(new SkyTileGrid.TileKey(0, 3, 0));
            assertTrue(Arrays.stream(tiles).anyMatch(key -> key == far));
            assertTrue(tiles.length <= 7 * 7 * SkyTileGrid.GROUPS);
            assertTrue(worker.maxOutstanding() <= CloudWorker.CAPACITY);
            assertFalse(worker.due(0, 384, 384));
            CloudDistanceFade.advanceCloudDistance(127, 16_666_667);
            assertTrue(worker.due(0, 384, 384), "a one-step change must still refresh when settled");
        } finally {
            CloudDistanceFade.set(saved);
        }
    }

    private static long[] plan(CloudWorker<Long> worker, CloudSource sky) {
        double range = CloudDistanceFade.capRange(SkyTileGrid.fieldRange(128));
        var view = new SceneSnapshot.View(384, 90, 384, 0, 6000, range, range, null, null, null);
        var cycle = worker.cycle(sky, view, GroundSnapshot.EMPTY);
        worker.drain(null);
        return cycle.visible();
    }

    @Test void reversingTheSliderUsesTheCurrentEdgeEvenWhenTheClockStops() {
        double saved = CloudDistanceFade.fadeEnd();
        try {
            CloudDistanceFade.set(192);
            for (int i = 0; i < 10; i++) CloudDistanceFade.advanceCloudDistance(64, 8_333_333);
            double edge = CloudDistanceFade.fadeEnd();
            assertTrue(edge > 192 && edge < 224);
            CloudDistanceFade.advanceCloudDistance(2, 0);
            assertEquals(edge, CloudDistanceFade.fadeEnd());
            CloudDistanceFade.advanceCloudDistance(2, 1_000_000_000);
            assertEquals(edge / (1 + 1.0 / 64), CloudDistanceFade.fadeEnd());
        } finally {
            CloudDistanceFade.set(saved);
        }
    }

    @Test void cloudSliderChangesKeepTheCullAndOpacityTogether() {
        double saved = CloudDistanceFade.fadeEnd();
        try {
            CloudDistanceFade.set(0);
            CloudDistanceFade.advanceCloudDistance(2, 0);
            assertEquals(32, CloudDistanceFade.fadeEnd());
            for (int target : new int[]{128, 2, 64}) {
                double end = 16 * target;
                for (int frame = 0; frame < 300 && CloudDistanceFade.fadeEnd() != end; frame++) {
                    double previous = CloudDistanceFade.fadeEnd();
                    int range = CloudDistanceFade.advanceCloudDistance(target, frame % 9 == 0 ? 1_000_000_000L : 16_666_667L);
                    double current = CloudDistanceFade.fadeEnd();
                    assertTrue(Math.abs(end - current) < Math.abs(end - previous));
                    // Shrinking the slider must not clip the geometry before the shared fade gets there.
                    double low = StyleABackend.fieldRange(range, CloudOptionValues.CloudDetail.LOW);
                    assertEquals(current, CloudDistanceFade.capRange(low));
                    assertEquals(current, CloudDistanceFade.capRange(SkyTileGrid.fieldRange(range)));
                    assertEquals(current, CloudDistanceFade.capRange(4096));
                    assertTrue(CloudDistanceFade.beyond(current, 0, current + 1, 1));
                    assertFalse(CloudDistanceFade.cellBeyond(current, 1));
                    for (int x = 0; x <= 2048; x++) {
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
