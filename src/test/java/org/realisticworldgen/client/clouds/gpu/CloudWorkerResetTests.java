package org.realisticworldgen.client.clouds.gpu;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.SkyTileGrid;
import org.realisticworldgen.client.clouds.source.SceneFixtureSource;
import org.realisticworldgen.client.clouds.style.a.StyleABuild;
import org.realisticworldgen.client.clouds.style.b.StyleBTileMesher;

import java.util.ArrayDeque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class CloudWorkerResetTests {
    // Hold exactly one real MAP build either side of its mutations, after the pump has claimed it.
    private static final class Gate implements CloudWorker.Mesher<StyleABuild> {
        final StyleBTileMesher puffy = new StyleBTileMesher();
        final CountDownLatch entered = new CountDownLatch(1), resume = new CountDownLatch(1);
        final boolean after;
        volatile boolean inside, overlap;
        long key;

        Gate(boolean after) { this.after = after; }
        public boolean mapDriven() { return true; }
        public boolean tileMapped(long id) { return puffy.tileMapped(id); }
        public void mapForget() {
            if (inside) overlap = true;
            puffy.mapForget();
        }
        private void hold() throws InterruptedException {
            entered.countDown();
            if (!resume.await(5, TimeUnit.SECONDS)) throw new AssertionError("reset waited for the builder");
        }
        public StyleABuild build(CloudWorker.Job job) throws Exception {
            if (entered.getCount() == 0) return puffy.build(job);
            assertEquals(CloudWorker.Kind.MAP, job.kind());
            key = SkyTileGrid.id(job.snapshot().tiles().iterator().next());
            inside = true;
            try {
                if (!after) hold();
                var result = puffy.build(job);
                if (after) hold();
                return result;
            } finally {
                inside = false;
            }
        }
    }

    @Test void closingDuringMapDoesNotClearWorkerCachesUnderTheBuilder() throws Exception {
        exercise(true, false);
    }

    @Test void lateMapCannotPrimeAReplacementSource() throws Exception {
        exercise(false, false);
    }

    @Test void replacementCannotReadAnUnretiredMap() throws Exception {
        exercise(false, true);
    }

    private static void exercise(boolean close, boolean after) throws Exception {
        var gate = new Gate(after);
        var tasks = new ArrayDeque<Runnable>();
        var storm = new SceneFixtureSource(SceneFixtureSource.Scene.S4, true);
        var next = new SceneFixtureSource(SceneFixtureSource.Scene.S3, true);
        var view = new SceneSnapshot.View(14976, 90, -1152, 0, 9000, 192, 192, null, null, null);
        try (var worker = new CloudWorker<>(gate, tasks::addLast)) {
            var start = worker.cycle(storm, view, GroundSnapshot.EMPTY);
            for (int i = 0; i < 16 && worker.mapSubmitted() == 0; i++) worker.topUp(storm, view, GroundSnapshot.EMPTY);
            assertTrue(start.due() > 0 && worker.mapSubmitted() > 0);
            var thread = Thread.ofPlatform().daemon().start(tasks.removeFirst());
            try {
                assertTrue(gate.entered.await(5, TimeUnit.SECONDS));
                if (close) worker.close();
                else if (after) {
                    assertTrue(gate.tileMapped(gate.key));
                    assertEquals(0, worker.cycle(next, view, GroundSnapshot.EMPTY).due());
                } else worker.reset();
            } finally {
                gate.resume.countDown();
                thread.join(5000);
            }
            assertFalse(thread.isAlive());
            assertNull(worker.firstFailure());
            assertEquals(0, worker.drain(null));
            assertEquals(1, worker.stale());
            if (!close && !after) assertEquals(0, worker.cycle(next, view, GroundSnapshot.EMPTY).due());
            assertFalse(gate.overlap, "mapForget raced the running mesher");
            assertFalse(gate.tileMapped(gate.key), "stale tile survived retirement");
            if (close) {
                assertEquals(0, worker.outstanding());
                return;
            }
            for (int i = 0; i < 20; i++) {
                worker.topUp(next, view, GroundSnapshot.EMPTY);
                while (!tasks.isEmpty()) tasks.removeFirst().run();
                worker.drain(r -> assertEquals(next.sourceId(), r.job().snapshot().sourceId()));
            }
            assertNull(worker.firstFailure());
            assertTrue(gate.tileMapped(gate.key));
            assertTrue(worker.completed() > 0);
        }
    }
}
