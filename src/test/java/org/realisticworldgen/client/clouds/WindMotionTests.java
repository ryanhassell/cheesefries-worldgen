package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.AtmosphereCloudDrift;
import org.realisticworldgen.client.clouds.gpu.CloudWorker;
import org.realisticworldgen.client.clouds.source.SceneFixtureSource;

import static org.junit.jupiter.api.Assertions.*;

class WindMotionTests {
    private final double saved = CloudDistanceFade.fadeEnd();
    private final SceneFixtureSource sky = new SceneFixtureSource(SceneFixtureSource.Scene.S3, true);
    private final CloudWorker<Long> worker = new CloudWorker<>(new CloudWorker.Mesher<Long>() {
        public boolean mapDriven() { return true; }
        public Long build(CloudWorker.Job job) { return job.key(); }
    }, Runnable::run);

    @AfterEach void reset() {
        worker.close();
        CloudDistanceFade.set(saved);
    }

    private void plan(int tick, double x, SceneSnapshot.Drift drift) {
        double r = CloudDistanceFade.fadeEnd();
        var view = new SceneSnapshot.View(x, 90, 300, tick, 6000, r, r, drift, drift, drift);
        worker.cycle(sky, view, GroundSnapshot.EMPTY);
        worker.drain(null);
    }

    @Test void fixedDistancePlansIncomingDeckBeforeItLeavesTheFadeBand() {
        double r = CloudDistanceFade.cloudEnd(24);
        CloudDistanceFade.set(r);
        double start = -r - 0.5;
        plan(0, start, null);
        long east = SkyTileGrid.id(new SkyTileGrid.TileKey(CloudSource.GROUP_LOW, 0, 0));
        assertEquals(Long.MIN_VALUE, worker.lastBuilt(east));
        var wind = new double[2];
        sky.steeringWind(start, 300, CloudSource.GROUP_LOW, wind);
        var motion = new AtmosphereCloudDrift();
        motion.advance(0, wind[0], wind[1]);
        int replans = 0;
        for (int tick = 1; tick < 20; tick++) {
            motion.advance(tick, wind[0], wind[1]);
            double x = start + 5 * tick;
            var drift = new SceneSnapshot.Drift(motion.x(), motion.z());
            if (worker.due(tick, x, 300, drift, drift, drift)) {
                plan(tick, x, drift);
                replans++;
            }
        }
        // One block inside the adjacent tile. Camera motion alone was only 95 blocks.
        assertEquals(1, CloudDistanceFade.opacity(1 + motion.x() - (start + 95), r));
        assertEquals(1L, worker.lastBuilt(east), "the deck must be requested at edge entry");
        assertEquals(1, replans);
    }

    @Test void windMustMoveTheEdgeIntoANewTile() {
        CloudDistanceFade.set(384);
        plan(0, -385, null);
        assertFalse(worker.due(1, -385, 300, null, new SceneSnapshot.Drift(-1, 0), null));
        assertFalse(worker.due(1, -385, 300, null, new SceneSnapshot.Drift(2, 0), null));
        assertTrue(worker.due(1, -385, 300, null, new SceneSnapshot.Drift(-2, 0), null));
    }

    @Test void wideBandKeepsItsCadenceUnderWind() {
        CloudDistanceFade.set(1024);
        plan(0, -1025, null);
        var drift = new SceneSnapshot.Drift(-40, 0);
        assertFalse(worker.due(19, -930, 300, drift, drift, drift));
        assertTrue(worker.due(20, -930, 300, drift, drift, drift));
    }
}
