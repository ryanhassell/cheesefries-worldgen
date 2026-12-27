package org.realisticworldgen.client.clouds.style.a;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudSmoothing;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.PackedFace;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.gpu.CloudWorker;
import org.realisticworldgen.client.clouds.gpu.PackedTile;
import org.realisticworldgen.client.clouds.gpu.TileStore;
import org.realisticworldgen.client.clouds.gpu.TileTransform;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

class StormContinuityTests {
    private final StyleAObjects<ByteBuffer> objects = new StyleAObjects<>();
    private final TileStore<ByteBuffer> store = new TileStore<>();
    private final TileStore.Gpu<ByteBuffer> gpu = new TileStore.Gpu<>() {
        public ByteBuffer create(String label, long capacity) {
            return ByteBuffer.allocate(Math.toIntExact(capacity)).order(ByteOrder.LITTLE_ENDIAN);
        }
        public void write(ByteBuffer buffer, byte[] data, int length) { buffer.put(0, data, 0, length); }
        public void close(ByteBuffer buffer) {}
    };

    @Test void movingStormKeepsItsWorldPositionThroughUploadAndCameraCrossings() {
        // At -20 m/s the storm travels 80 blocks between live captures. The camera moves east across x=0.
        objects.live(true);
        accept(storm(80, -1, 0));
        assertEquals(1, store.drain(gpu, TileStore.BUDGET_LOW, 0));
        objects.frame(view(0), store, gpu);
        checkFrame(80);
        accept(storm(0, -1, 80));
        checkFrame(80); // replacement still queued
        assertEquals(1, store.drain(gpu, TileStore.BUDGET_LOW, 80));
        for (double tick = 80; tick <= 80 + CloudSmoothing.FADE_IN_TICKS; tick += .5) {
            checkFrame(tick);
        }
        assertEquals(1, objects.crossFades());
        assertEquals(0, objects.handOvers());
        assertEquals(2, store.writes());
        assertEquals(2 * PackedFace.BYTES, store.bytesWritten());
        assertEquals(1, store.size());
        assertEquals(1, store.frees());
    }

    private double stormX(double weather, long game) {
        var view = viewAt(weather, game);
        var draws = objects.frame(view, store, gpu);
        assertEquals(1, draws.size());
        return draws.getFirst().model().m30();
    }

    @Test void aWeatherCorrectionCannotRewindAStormDissolve() {
        objects.live(true);
        accept(storm(80, -1, 0));
        assertEquals(1, store.drain(gpu, TileStore.BUDGET_LOW, 0));
        objects.frame(viewAt(0, 0), store, gpu);
        objects.frame(viewAt(79, 79), store, gpu);
        accept(storm(0, -1, 80));
        assertEquals(1, store.drain(gpu, TileStore.BUDGET_LOW, 80));
        for (int i = 0; i <= 180; i++) {
            double partial = (i % 3) / 3.0;
            long game = 80 + i / 3;
            double weather = 80 + (game - 80 + partial) * 1.4;
            var draws = objects.frame(viewAt(weather, game), store, gpu, null, partial);
            double incoming = 0;
            for (var draw : draws) {
                if (!draw.complement()) incoming += StyleAObjects.presence(draw);
                assertEquals(80 - weather, draw.model().m30(), 1e-5);
            }
            assertEquals(CloudSmoothing.snap(CloudSmoothing.progress(80, game + partial,
                    CloudSmoothing.FADE_IN_TICKS)), incoming, 1e-7);
        }
    }

    @Test void sleepHoldsResidentStormUntilTheNextCapture() {
        objects.live(true);
        accept(storm(0, .17, 100));
        assertEquals(1, store.drain(gpu, TileStore.BUDGET_LOW, 0));
        objects.frame(view(100), store, gpu);
        assertEquals(13.6, stormX(180, 180), 1e-5);
        // A 10 m/s storm at the default 33% rounds to 3.4 m/s on the wire.
        assertEquals(13.6, stormX(12180, 181), 1e-5);
        assertEquals(13.6, stormX(12195, 196), 1e-5);
        assertEquals(13.6, stormX(24195, 197), 1e-5);
        accept(storm(20, .17, 24195));
        assertEquals(1, store.drain(gpu, TileStore.BUDGET_LOW, 197));
        objects.frame(viewAt(24195, 197), store, gpu);
        assertEquals(33.6, stormX(24275, 277), 1e-5);
    }

    @Test void delayedStormUploadCannotExtrapolateAcrossSleep() {
        objects.live(true);
        objects.frame(view(100), store, gpu);
        accept(storm(5, .5, 100));
        objects.frame(viewAt(12100, 101), store, gpu);
        assertEquals(1, store.drain(gpu, TileStore.BUDGET_LOW, 102));
        objects.frame(viewAt(12101, 102), store, gpu);
        assertEquals(5, stormX(12181, 182), 1e-5);
        objects.clear(store, gpu);
        accept(storm(20, .5, 100));
        assertEquals(1, store.drain(gpu, TileStore.BUDGET_LOW, 200));
        objects.frame(viewAt(100, 200), store, gpu);
        assertEquals(60, stormX(180, 280), 1e-5);
    }

    @Test void normalSlewAndBackwardsReanchorUseDifferentClocks() {
        objects.live(true);
        accept(storm(3, -.5, 2000));
        assertEquals(1, store.drain(gpu, TileStore.BUDGET_LOW, 0));
        objects.frame(viewAt(2000, 0), store, gpu);
        // Even the fastest ordinary slew can span more than 40 weather ticks between renders.
        assertEquals(-72, stormX(2150, 100), 1e-5);
        assertEquals(-72, stormX(100, 101), 1e-5);
        accept(storm(-60, -.5, 100));
        assertEquals(1, store.drain(gpu, TileStore.BUDGET_LOW, 101));
        objects.frame(viewAt(100, 101), store, gpu);
        assertEquals(-100, stormX(180, 181), 1e-5);
    }

    private static StyleAObjects.View viewAt(double weather, long game) {
        return new StyleAObjects.View(0, 90, 0, weather, game, null, null, null, 512, 512, 1, null);
    }

    private void checkFrame(double tick) {
        var view = view(tick);
        var draws = objects.frame(view, store, gpu);
        assertTrue(draws.size() <= 2);
        for (var draw : draws) {
            assertEquals(1, draw.faces());
            // Read the actual face selected by the draw, including any repacked outgoing face.
            int word = draw.buffer().getInt(draw.runs()[0] * PackedFace.BYTES);
            double worldX = view.camX() + draw.model().m30() + draw.model().m00() * PackedFace.x(word);
            assertEquals(80 - tick, worldX, 1e-5, "storm x at tick " + tick);
        }
        for (int i = 0; i < CloudSmoothing.LEVEL_STEPS; i++) {
            double noise = (i + .5) / CloudSmoothing.LEVEL_STEPS;
            int hits = 0;
            for (var draw : draws) if (StyleAObjects.cellPresent(draw, noise)) hits++;
            assertEquals(1, hits);
        }
    }

    @Test void identicalBytesOnlySkipTheFadeWhenPlacementAlsoMatches() {
        assertFalse(StyleAObjects.sameMesh(storm(0, -1, 0), storm(0, -1, 80)));
        assertFalse(StyleAObjects.sameMesh(storm(0, -1, 0), storm(0, 1, 0)));
        assertTrue(StyleAObjects.sameMesh(storm(0, 0, 0), storm(0, 0, 80)));
    }

    @Test void meshedThunderstormKeepsItsUndersideThroughTheRebuild() {
        objects.live(true);
        var mesher = new StyleATileMesher();
        uploadStorm(mesher, 0);
        objects.frame(view(0), store, gpu);
        double before = undersideX(80);
        uploadStorm(mesher, 80);
        double jump = undersideX(80) - before;
        assertEquals(0, jump, 1e-4, "storm displacement at upload");

        // Measure frame bookkeeping during the fade, excluding meshing, uploads and the test's face decoding.
        var middle = view(110);
        long[] nanos = new long[1000];
        for (int i = -2000; i < nanos.length; i++) {
            long start = System.nanoTime();
            var draws = objects.frame(middle, store, gpu);
            if (i >= 0) nanos[i] = System.nanoTime() - start;
            assertEquals(4, draws.size()); // tower and foot, each in two slots
        }
        Arrays.sort(nanos);
        System.out.printf(Locale.ROOT, "Style A storm jump %.4f blocks, %d bytes in %d writes, "
                        + "4 draws at mid-fade, 1000 warmed CPU frames p50 %.3f us p99 %.3f us%n",
                jump, store.bytesWritten(), store.writes(), nanos[499] / 1e3, nanos[989] / 1e3);
        assertEquals(before - 36, undersideX(110), 1);
        assertEquals(before - 72, undersideX(140), 1);
        assertEquals(4, store.writes());
        assertEquals(2, store.size());
        assertEquals(0, mesher.dropped());
    }

    @Test void shallowSupercellMovesOneUndersideThroughAWholeMeshFade() {
        objects.live(true);
        var mesher = new StyleATileMesher();
        // Translate the shallow contour fixture vertically while it drifts.
        for (long tick : new long[] {0, 80}) {
            double base = 277.2 + tick * .045;
            var cell = new CloudCell(2303374185L, CloudCell.KIND_SUPERCELL, CloudGeometry.STAGE_MATURE,
                    -257.25 + tick * .05, 150.75, 1, 0, 877, .34039, 13.26, .00008759, 1.35,
                    base, base + 62.82, base + 62.82, base + 34.86, base + 62.82, 518.95, .959365, .282166);
            var camera = new SceneSnapshot.View(0, 96, 0, tick, 6000, 2048, 2048, null, null, null);
            var scene = SceneSnapshot.capture(new Sky(tick), camera, List.of(), GroundSnapshot.EMPTY, List.of(cell));
            var job = new CloudWorker.Job(CloudWorker.Kind.STORM, CloudWorker.stormKey(cell.id()), null, cell,
                    Math.hypot(cell.x(), cell.z()), tick == 0, tick, 1, scene);
            var build = mesher.build(job);
            assertEquals(1, build.parts().size());
            assertEquals(StyleAPart.STORM, build.parts().getFirst().kind());
            objects.accept(build, store, gpu);
            assertEquals(1, store.drain(gpu, TileStore.BUDGET_LOW, tick));
            var v = new StyleAObjects.View(0, 96, 0, tick, tick, null, null, null, 2048, 2048, 1, null);
            assertEquals(1, objects.frame(v, store, gpu).size());
        }
        for (int half = 1; half <= 120; half++) {
            double t = 80 + half * .5;
            var v = new StyleAObjects.View(0, 96, 0, t, (long) t, null, null, null, 2048, 2048, 1, null);
            var draws = objects.frame(v, store, gpu, null, t - (long) t);
            float alpha = CloudSmoothing.snap(half / 120.);
            assertEquals(alpha > 0 && alpha < 1 ? 2 : 1, draws.size());
            for (var draw : draws) {
                assertEquals(alpha, draw.alpha());
                assertEquals(174.2 + 3.6 * half / 120., draw.model().m31(), 1e-4);
            }
            assertNull(objects.blend());
        }
        assertEquals(2, store.writes());
        assertEquals(1, store.size());
    }

    private void uploadStorm(StyleATileMesher mesher, long tick) {
        // -24 m/s travels exactly four 24-block cells per 80 ticks.
        var cell = new CloudCell(7, CloudCell.KIND_THUNDER, CloudGeometry.STAGE_MATURE, 96 - 1.2 * tick, 0,
                -24, 0, 432, .5, 22, .05, 4, 200, 520, 550, 440, 550, 576, -1, 0);
        var camera = new SceneSnapshot.View(view(tick).camX(), 90, 0, tick, 6000, 512, 512, null, null, null);
        var scene = SceneSnapshot.capture(new Sky(tick), camera, List.of(), GroundSnapshot.EMPTY, List.of(cell));
        var job = new CloudWorker.Job(CloudWorker.Kind.STORM, CloudWorker.stormKey(cell.id()), null, cell,
                Math.abs(cell.x() - camera.camX()), tick == 0, tick, 1, scene);
        objects.accept(mesher.build(job), store, gpu);
        long bytes = store.bytesWritten();
        assertEquals(2, store.drain(gpu, TileStore.BUDGET_LOW, tick));
        assertTrue(store.bytesWritten() - bytes <= TileStore.BUDGET_LOW);
    }

    private double undersideX(double tick) {
        var camera = view(tick);
        double sum = 0, weight = 0;
        for (var draw : objects.frame(camera, store, gpu)) {
            double opacity = StyleAObjects.presence(draw);
            int[] runs = draw.runs();
            for (int i = 0; i < runs.length; i += 2) {
                for (int j = runs[i]; j < runs[i] + runs[i + 1]; j++) {
                    int offset = j * PackedFace.BYTES;
                    if (PackedFace.direction(draw.buffer().getInt(offset + 4)) != TileTransform.DOWN) continue;
                    double x = PackedFace.x(draw.buffer().getInt(offset)) + .5;
                    sum += opacity * (camera.camX() + draw.model().m30() + draw.model().m00() * x);
                    weight += opacity;
                }
            }
        }
        assertTrue(weight > 100);
        return sum / weight;
    }

    private record Sky(double tick) implements CloudSource {
        public long sourceId() { return 1; }
        public boolean ready() { return true; }
        public void layers(double x, double z, double y, LayerStack out) { out.clear(y); }
        public void cells(double x, double z, double radius, List<CloudCell> out) {}
        public void steeringWind(double x, double z, int group, double[] out) { out[0] = out[1] = 0; }
        public float rainIntensity(double x, double z) { return 1; }
    }

    private void accept(StyleAPart part) {
        objects.accept(new StyleABuild(1, List.of(part), 0), store, gpu);
    }

    private static StyleAObjects.View view(double tick) {
        return new StyleAObjects.View(tick - 96, 90, 0, tick, (long) tick, null, null, null, 512, 512, 1, null);
    }

    private static StyleAPart storm(double x, double velocity, double tick) {
        var faces = new PackedFace.Builder();
        faces.add(0, 0, 0, TileTransform.DOWN, false, 0, 0x555555);
        var mesh = new PackedTile(0, PackedTile.Faces.of(faces.pack()), null, x, 200, 0, 4, 4, 4);
        return new StyleAPart(StyleAPart.STORM, mesh, 1, 1, null, x, 200, 0, x + 4, 204, 4,
                true, false, x, 0, velocity, 0, tick);
    }
}
