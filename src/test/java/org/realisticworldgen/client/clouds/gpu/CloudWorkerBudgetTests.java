package org.realisticworldgen.client.clouds.gpu;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.source.DebugSkySource;
import org.realisticworldgen.client.clouds.source.SceneFixtureSource;

import static org.junit.jupiter.api.Assertions.*;

class CloudWorkerBudgetTests {
    // A mesher whose map already has every tile. A move can request both first builds and fresh map captures.
    private static final CloudWorker.Mesher<Long> MESH = new CloudWorker.Mesher<>() {
        public boolean mapDriven() { return true; }
        public Long build(CloudWorker.Job job) { return job.key(); }
    };

    @Test void mapCapturesAndMeshSubmissionsShareOneQueueLimit() {
        var source = new SceneFixtureSource(SceneFixtureSource.Scene.S3);
        try (var worker = new CloudWorker<>(MESH, Runnable::run)) {
            for (int i = 0; i < 4; i++) {
                var view = new SceneSnapshot.View(i * 6000, 90, 0, i * 80, 6000, 2200, 2200, null, null, null);
                var cycle = worker.cycle(source, view, GroundSnapshot.EMPTY);
                assertTrue(cycle.due() > CloudWorker.CAPACITY);
                assertEquals(cycle.due(), cycle.submitted() + cycle.deferred());
                worker.drain(null);
            }
            assertTrue(worker.mapDone() > 0);
            assertTrue(worker.maxOutstanding() <= CloudWorker.CAPACITY, "outstanding " + worker.maxOutstanding());
        }
    }

    @Test void motionAndRangeChangesKeepLiveCaptureAndSubmissionBounded() {
        int[] tick = {0};
        var source = new DebugSkySource(DebugSkySource.Mode.RIGID, 200, 0, 0, () -> tick[0]);
        try (var worker = new CloudWorker<>(MESH, Runnable::run)) {
            for (; tick[0] < 240; tick[0]++) {
                int t = tick[0];
                double x = -96 + t * 4, range = t < 60 || t >= 180 ? 192 : 1024;
                var drift = new SceneSnapshot.Drift(source.driftX(), 0);
                var view = new SceneSnapshot.View(x, 90, 0, t, 6000, range, range, drift, drift, drift);
                long before = worker.submitted();
                if (worker.due(t, x, 0)) worker.cycle(source, view, GroundSnapshot.EMPTY);
                else worker.topUp(source, view, GroundSnapshot.EMPTY);
                assertTrue(worker.submitted() - before <= CloudWorker.LIVE_JOBS_PER_CALL);
                assertTrue(worker.outstanding() <= CloudWorker.CAPACITY);
                worker.drain(null);
            }
            assertTrue(worker.completed() > 0 && worker.mapDone() > 0);
            assertTrue(worker.captureMaxNodes() <= CloudWorker.MAP_BAND_NODES);
            assertEquals(0, worker.failures());
        }
    }
}
