package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.gpu.CloudWorker;
import org.realisticworldgen.client.clouds.source.SceneFixtureSource;

import static org.junit.jupiter.api.Assertions.*;

class DistanceMotionTests {
    private final double saved = CloudDistanceFade.fadeEnd();
    private final SceneFixtureSource sky = new SceneFixtureSource(SceneFixtureSource.Scene.S3);
    private final CloudWorker<Long> worker = new CloudWorker<>(new CloudWorker.Mesher<Long>() {
        public boolean mapDriven() { return true; }
        public Long build(CloudWorker.Job job) { return job.key(); }
    }, Runnable::run);

    @AfterEach void reset() {
        worker.close();
        CloudDistanceFade.set(saved);
    }

    private void plan(double x) {
        double r = CloudDistanceFade.fadeEnd();
        var view = new SceneSnapshot.View(x, 90, 384, 0, 6000, r, r, null, null, null);
        var cycle = worker.cycle(sky, view, GroundSnapshot.EMPTY);
        worker.drain(null);
        if (r < 384) assertTrue(worker.readyForHandover(cycle.visible()));
    }

    @Test void movingCameraCanOutrunTheOldPlanWhileTheSliderGrows() {
        CloudDistanceFade.set(32);
        plan(-40);
        CloudDistanceFade.advanceCloudDistance(128, 50_000_000);
        assertFalse(worker.due(1, 48, 384), "the 96 block and fade-band triggers are both idle");
        assertTrue(worker.due(1, 48, 384, null, null, null));
        plan(48);
        for (int g = 0; g < 3; g++) {
            assertEquals(0, worker.lastBuilt(SkyTileGrid.id(new SkyTileGrid.TileKey(g, 0, 0))));
        }
        for (int i = 0; i < 8; i++) {
            CloudDistanceFade.advanceCloudDistance(128, 50_000_000);
            assertFalse(worker.due(1, i % 2 == 0 ? -40 : 48, 384, null, null, null),
                    "both sides already delivered");
        }
    }

    @Test void pausedGrowingEdgeChecksThePreviousRadiusForThePreviousPlan() {
        CloudDistanceFade.set(32);
        plan(-32.5);
        CloudDistanceFade.advanceCloudDistance(128, 50_000_000);
        assertEquals(32.5, CloudDistanceFade.fadeEnd());
        assertFalse(worker.due(0, -32.5, 384, null, null, null), "exact tangency");
        CloudDistanceFade.advanceCloudDistance(128, 50_000_000);
        assertTrue(worker.due(0, -32.5, 384, null, null, null));
        plan(-32.5);
        assertFalse(worker.due(0, -32.5, 384, null, null, null));
    }

    @Test void shrinkingRangeStillTracksCloudSpaceMotion() {
        CloudDistanceFade.set(48);
        plan(-50);
        CloudDistanceFade.advanceCloudDistance(2, 50_000_000);
        assertFalse(worker.due(1, -50, 384, null, null, null));
        assertFalse(worker.due(1, -50, 384, null, new SceneSnapshot.Drift(-2, 0), null));
        assertTrue(worker.due(1, -50, 384, null, new SceneSnapshot.Drift(-3, 0), null));
    }

    @Test void combinedGrowthAndTravelCannotSkipTheFirstWideTile() {
        CloudDistanceFade.set(384); // 24 chunks, a 96-block fade band
        plan(-385);
        CloudDistanceFade.advanceCloudDistance(32, 50_000_000);
        assertFalse(worker.due(1, -383, 384), "neither movement nor expansion alone is due");
        assertTrue(worker.due(1, -383, 384, null, null, null));
        plan(-383);
        for (int g = 0; g < SkyTileGrid.GROUPS; g++) {
            assertEquals(0, worker.lastBuilt(SkyTileGrid.id(new SkyTileGrid.TileKey(g, 0, 0))));
        }
        for (int tick = 2; tick <= 14; tick++) {
            CloudDistanceFade.advanceCloudDistance(32, 50_000_000);
            assertFalse(worker.due(tick, -385 + 2 * tick, 384, null, null, null), "no repeated replanning");
        }
        assertEquals(1, CloudDistanceFade.opacity(357, CloudDistanceFade.fadeEnd()));
    }

    @Test void wideFadeKeepsItsNormalCadence() {
        CloudDistanceFade.set(2048);
        plan(384);
        CloudDistanceFade.advanceCloudDistance(2, 50_000_000);
        assertFalse(worker.due(0, 479, 384, null, null, null));
        assertTrue(worker.due(0, 480, 384, null, null, null));
        assertTrue(worker.due(20, 384, 384, null, null, null));
    }
}
