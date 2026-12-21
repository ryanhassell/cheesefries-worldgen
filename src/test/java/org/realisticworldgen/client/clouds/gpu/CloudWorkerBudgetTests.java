package org.realisticworldgen.client.clouds.gpu;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.SkyTileGrid;
import org.realisticworldgen.client.clouds.source.DebugSkySource;
import org.realisticworldgen.client.clouds.source.SceneFixtureSource;

import static org.junit.jupiter.api.Assertions.*;

class CloudWorkerBudgetTests {
    @Test void queuedMapsStayInCaptureOrderAndCannotStarveMeshes() {
        var source = new DebugSkySource(DebugSkySource.Mode.RIGID, 200, 0, 0, () -> 0);
        var tasks = new java.util.ArrayDeque<Runnable>();
        var built = new java.util.ArrayList<CloudWorker.Job>();
        var mesher = new CloudWorker.Mesher<Long>() {
            public boolean mapDriven() { return true; }
            public Long build(CloudWorker.Job job) { built.add(job); return job.key(); }
        };
        try (var worker = new CloudWorker<>(mesher, tasks::addLast)) {
            var view = new SceneSnapshot.View(384, 90, 384, 0, 6000, 2200, 2200, null, null, null);
            worker.cycle(source, view, GroundSnapshot.EMPTY);
            for (int i = 0; i < 16 && worker.mapSubmitted() < 2; i++) {
                worker.topUp(source, view, GroundSnapshot.EMPTY);
            }
            assertTrue(worker.mapSubmitted() >= 2 && worker.submitted() >= 2);
            for (int i = 0; i < 4; i++) tasks.removeFirst().run();
            assertEquals(CloudWorker.Kind.MAP, built.get(0).kind());
            assertEquals(CloudWorker.Kind.TILE, built.get(1).kind());
            assertEquals(CloudWorker.Kind.MAP, built.get(2).kind());
            assertEquals(CloudWorker.Kind.TILE, built.get(3).kind());
            assertTrue(built.get(0).key() < built.get(2).key(), "oldest map capture first");
            assertEquals(2, worker.drain(null));
        }
    }

    @Test void teleportDropsOnlyDistantCapturesAndFreshMapsCanMeshOnAPausedClock() {
        var source = new DebugSkySource(DebugSkySource.Mode.RIGID, 200, 0, 0, () -> 0);
        var tasks = new java.util.ArrayDeque<Runnable>();
        var mapped = new java.util.HashSet<Long>();
        var mesher = new CloudWorker.Mesher<Long>() {
            public boolean mapDriven() { return true; }
            public boolean tileMapped(long id) { return mapped.contains(id); }
            public Long build(CloudWorker.Job job) {
                if (job.kind() == CloudWorker.Kind.MAP) {
                    for (var tile : job.snapshot().tiles()) mapped.add(SkyTileGrid.id(tile));
                }
                return job.key();
            }
        };
        try (var worker = new CloudWorker<>(mesher, tasks::addLast)) {
            long[] visible = null;
            for (double x : new double[]{384, 384, 384 + 12 * SkyTileGrid.TILE}) {
                var view = new SceneSnapshot.View(x, 90, 384, 0, 6000, 192, 192, null, null, null);
                visible = worker.cycle(source, view, GroundSnapshot.EMPTY).visible();
                for (int i = 0; i < 16; i++) worker.topUp(source, view, GroundSnapshot.EMPTY);
                assertEquals(3, worker.queued(), "one capture per visible tile");
            }
            assertEquals(6, worker.mapSubmitted(), "the repeated cycle reuses the original captures");
            while (!tasks.isEmpty()) tasks.removeFirst().run();
            assertEquals(0, worker.drain(null));
            assertEquals(3, mapped.size());
            for (long key : visible) assertTrue(mapped.contains(key));
            var paused = new SceneSnapshot.View(384 + 12 * SkyTileGrid.TILE, 90, 384, 0, 6000, 192, 192, null, null, null);
            assertEquals(3, worker.topUp(source, paused, GroundSnapshot.EMPTY));
            while (!tasks.isEmpty()) tasks.removeFirst().run();
            assertEquals(3, worker.drain(null));
            assertTrue(worker.readyForHandover(visible));
            assertEquals(0, worker.outstanding());
        }
    }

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
