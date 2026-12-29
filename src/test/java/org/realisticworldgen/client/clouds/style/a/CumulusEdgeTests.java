package org.realisticworldgen.client.clouds.style.a;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.*;
import org.realisticworldgen.client.clouds.gpu.CloudWorker;
import org.realisticworldgen.client.clouds.gpu.TileStore;
import org.realisticworldgen.client.clouds.gpu.TileTransform;
import org.realisticworldgen.client.clouds.style.b.StyleBTileMesher;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CumulusEdgeTests {
    private final double saved = CloudDistanceFade.fadeEnd();

    @AfterEach void restore() {
        CloudDistanceFade.set(saved);
    }

    // Seed 847 puts a fair cloud at (-11.79, -1183.67). Only its centre tile owns it.
    private static final class Sky implements CloudSource {
        public long sourceId() { return 847; }
        public boolean ready() { return true; }
        public boolean live() { return true; }
        public double tick() { return 100; }
        public float rainIntensity(double x, double z) { return 0; }
        public void steeringWind(double x, double z, int group, double[] out) {}
        public void cells(double x, double z, double radius, List<CloudCell> out) {}
        public void layers(double x, double z, double ground, LayerStack s) {
            s.clear(ground);
            if (Math.abs(x + 12) >= 55 || Math.abs(z + 1184) >= 55) return;
            s.lowType = LayerStack.CUMULUS;
            s.lowCover = .5f;
            s.lowBaseY = 204;
            s.lowTopY = 297;
        }
    }

    @Test void evolvedPlansAcrossTheSeamAtEightChunks() {
        check(new StyleATileMesher(), 8, 140);
    }

    @Test void puffyKeepsTheOverhangEvenBeyondTheFullFieldAtTwoChunks() {
        check(new StyleBTileMesher(), 2, 129);
    }

    @Test void lowWindCanBringAnOwnerIntoReachBeforeTheNextRegularPlan() {
        CloudDistanceFade.set(CloudDistanceFade.cloudEnd(2));
        double start = 33 + StyleATileMesher.CUMULUS_REACH;
        var view = new SceneSnapshot.View(start, 90, -1184, 0, 6000, 32, 32, null, null, null);
        try (var worker = new CloudWorker<>(new StyleATileMesher(), Runnable::run)) {
            var plan = worker.cycle(new Sky(), view, GroundSnapshot.EMPTY);
            assertEquals(3, plan.visible().length);
            var drift = new SceneSnapshot.Drift(2, 0);
            assertFalse(worker.due(1, start, -1184, null, drift, drift));
            assertTrue(worker.due(1, start, -1184, drift, null, null));
        }
    }

    private static void check(CloudWorker.Mesher<StyleABuild> mesher, int chunks, int x) {
        var sky = new Sky();
        double edge = CloudDistanceFade.cloudEnd(chunks);
        CloudDistanceFade.set(edge);
        var view = new SceneSnapshot.View(x, 90, -1184, 0, 6000, edge, edge, null, null, null);
        var store = new TileStore<ByteBuffer>();
        var gpu = new TileStore.Gpu<ByteBuffer>() {
            public ByteBuffer create(String label, long size) {
                return ByteBuffer.allocate(Math.toIntExact(size)).order(ByteOrder.LITTLE_ENDIAN);
            }
            public void write(ByteBuffer b, byte[] data, int length) { b.put(0, data, 0, length); }
            public void close(ByteBuffer b) {}
        };
        var objects = new StyleAObjects<ByteBuffer>();
        objects.live(true);
        try (var worker = new CloudWorker<>(mesher, Runnable::run)) {
            var plan = worker.cycle(sky, view, GroundSnapshot.EMPTY);
            for (int i = 0; i < 32 && !worker.readyForHandover(plan.visible()); i++) {
                worker.drain(result -> objects.accept(result.output(), store, gpu));
                worker.topUp(sky, view, GroundSnapshot.EMPTY);
            }
            assertEquals(0, worker.failures());
            assertTrue(worker.readyForHandover(plan.visible()));
            assertFalse(worker.due(1, x, -1184, null, null, null));
            store.drain(gpu, TileStore.BUDGET_LOW, 0);
            double field = SkyTileGrid.fieldRange(chunks);
            var pose = new StyleAObjects.View(x, 90, -1184, 100, 0, null, null, null,
                    field, SkyTileGrid.deckRange(field), 1, null);
            var draws = objects.frame(pose, store, gpu, mesher instanceof StyleBTileMesher ? new ArrayList<>() : null);
            assertEquals(1, draws.size(), "the adjacent owner must supply the visible cloud");
            var d = draws.getFirst();
            assertEquals(StyleAPart.FAIR, d.kind());
            assertEquals(edge, d.edgeEnd());
            assertTrue(d.band());
            assertTrue(nearestDown(d) < CloudDistanceFade.fadeStart(edge));
            // The expanded plan adds only the low owner. Its faces still disappear at the slider edge.
            assertEquals(4, plan.visible().length);
            CloudDistanceFade.set(CloudDistanceFade.cloudEnd(2));
            var away = new StyleAObjects.View(180, 90, -1184, 100, 1, null, null, null, 128, 256, 1, null);
            assertTrue(objects.frame(away, store, gpu).isEmpty());
        } finally {
            store.clear(gpu);
        }
    }

    private static double nearestDown(StyleAObjects.Draw<ByteBuffer> draw) {
        var model = draw.model();
        var bytes = draw.buffer();
        double nearest = Double.POSITIVE_INFINITY;
        for (int i = 0; i < draw.runs().length; i += 2) {
            for (int j = draw.runs()[i]; j < draw.runs()[i] + draw.runs()[i + 1]; j++) {
                int p = j * PackedFace.BYTES;
                if (PackedFace.direction(bytes.getInt(p + 4)) != TileTransform.DOWN) continue;
                int word = bytes.getInt(p);
                double x = model.m30() + (PackedFace.x(word) + .5) * model.m00();
                double z = model.m32() + (PackedFace.z(word) + .5) * model.m22();
                nearest = Math.min(nearest, Math.hypot(x, z));
            }
        }
        return nearest;
    }
}
