package org.realisticworldgen.client.clouds.style.a;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudDistanceFade;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.PackedFace;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.gpu.CloudWorker;
import org.realisticworldgen.client.clouds.gpu.TileTransform;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AdvancingAnvilTests {
    private record Sky(double tick, CloudCell cell) implements CloudSource {
        public long sourceId() { return 1; }
        public boolean ready() { return true; }
        public boolean live() { return true; }
        public void layers(double x, double z, double y, LayerStack out) { out.clear(y); }
        public void cells(double x, double z, double radius, List<CloudCell> out) { out.add(cell); }
        public void steeringWind(double x, double z, int group, double[] out) { out[0] = out[1] = 0; }
        public float rainIntensity(double x, double z) { return 0; }
    }

    private static Sky storm(int tick, double start, double dirX, double dirZ) {
        double r = 1200, age = .65;
        return new Sky(tick, new CloudCell(439209428, CloudCell.KIND_SUPERCELL, CloudGeometry.STAGE_MATURE,
                start - tick * 3.2 / 20, 0, -3.2, 0, r, age, 28, .002,
                6, 258, 518, 530, 463, 518, r * CloudGeometry.anvilSpread(age), dirX, dirZ));
    }

    private static SceneSnapshot.View view(Sky sky) {
        return new SceneSnapshot.View(0, 142, 0, (long) sky.tick, 4400, 384, 384, null, null, null);
    }

    private static boolean planned(Sky sky) {
        try (var worker = new CloudWorker<Long>(job -> job.key(), Runnable::run)) {
            var cycle = worker.cycle(sky, view(sky), GroundSnapshot.EMPTY);
            long key = CloudWorker.stormKey(sky.cell.id());
            return Arrays.stream(cycle.visible()).anyMatch(k -> k == key);
        }
    }

    private static StyleAPart packed(Sky sky) {
        var scene = SceneSnapshot.capture(sky, view(sky), List.of(), GroundSnapshot.EMPTY, List.of(sky.cell));
        var job = new CloudWorker.Job(CloudWorker.Kind.STORM, CloudWorker.stormKey(sky.cell.id()), null,
                sky.cell, sky.cell.x(), true, (long) sky.tick, 1, scene);
        var mesher = new StyleATileMesher();
        mesher.detail(1, false);
        var part = mesher.build(job).parts().stream().filter(p -> p.kind() == StyleAPart.STORM).findFirst().orElseThrow();
        assertEquals(0, mesher.dropped());
        return part;
    }

    private static double nearestDownFace(StyleAPart part, int tick) {
        var pose = new StyleAObjects.View(0, 142, 0, tick, tick, null, null, null, 384, 384, 1, null);
        var model = StyleAObjects.place(pose, part, part.mesh()).model();
        var mesh = part.mesh().body();
        var bytes = ByteBuffer.wrap(mesh.bytes()).order(ByteOrder.LITTLE_ENDIAN);
        double min = Double.POSITIVE_INFINITY;
        for (int i = mesh.start()[TileTransform.DOWN]; i < mesh.start()[TileTransform.DOWN + 1]; i++) {
            int w = bytes.getInt(i * PackedFace.BYTES);
            double x = model.m30() + (PackedFace.x(w) + .5) * model.m00();
            double z = model.m32() + (PackedFace.z(w) + .5) * model.m22();
            min = Math.min(min, Math.hypot(x, z));
        }
        return min;
    }

    @Test void movingAnvilIsPlannedBeforeItsFirstOpaqueFace() {
        double saved = CloudDistanceFade.fadeEnd();
        try {
            CloudDistanceFade.setRenderDistance(12);
            var sky = storm(0, 3500, -1, 0);
            var part = packed(sky);
            assertEquals(1, CloudDistanceFade.opacity(nearestDownFace(part, 0), 384));
            assertTrue(planned(sky), "the stretched anvil already covers the camera's neighbourhood");
            // Constant velocity and shape. At x=3800 the same packed storm
            // has entered the blend band even though its raw radius has not.
            var edge = storm(0, 3800, -1, 0);
            var entering = packed(edge);
            double opacity = CloudDistanceFade.opacity(nearestDownFace(entering, 0), 384);
            assertTrue(opacity > 0 && opacity < 1);
            assertTrue(planned(edge));
            try (var worker = new CloudWorker<Long>(job -> job.key(), Runnable::run)) {
                double previous = opacity;
                for (int tick = 0; tick <= 2800; tick += 20) {
                    var advancing = storm(tick, 3800, -1, 0);
                    var cycle = worker.cycle(advancing, view(advancing), GroundSnapshot.EMPTY);
                    worker.drain(result -> {});
                    long key = CloudWorker.stormKey(advancing.cell.id());
                    assertTrue(Arrays.stream(cycle.visible()).anyMatch(k -> k == key));
                    double now = CloudDistanceFade.opacity(nearestDownFace(entering, tick), 384);
                    assertTrue(now >= previous && now - previous < .04);
                    previous = now;
                }
                assertEquals(1, previous);
            }
        } finally {
            CloudDistanceFade.set(saved);
        }
    }

    @Test void downshearTipCanReachTheFadeEvenAtNativeScale() {
        double saved = CloudDistanceFade.fadeEnd();
        try {
            CloudDistanceFade.setRenderDistance(8);
            var a = storm(0, 2257, -1, 0).cell;
            var tip = new Sky(0, new CloudCell(a.id(), a.kind(), a.stage(), a.x(), a.z(), a.vx(), a.vz(),
                    800, a.a(), a.w(), a.coreRate(), a.flashPerMin(), a.baseY(), a.topY(), a.elY(),
                    a.anvilBaseY(), a.anvilTopY(), 2000, -1, 0));
            assertTrue(nearestDownFace(packed(tip), 0) < 256);
            assertTrue(planned(tip));
        } finally {
            CloudDistanceFade.set(saved);
        }
    }

    @Test void remoteOrReversedAnvilsStayOutAndNormalCellsStillPass() {
        double saved = CloudDistanceFade.fadeEnd();
        try {
            CloudDistanceFade.setRenderDistance(12);
            assertFalse(planned(storm(0, 3500, 1, 0)));
            assertFalse(planned(storm(0, 3500, 0, -1)));
            assertFalse(planned(storm(0, 5200, -1, 0)));
            var a = storm(0, 3500, 0, 1).cell;
            var rotated = new Sky(0, new CloudCell(a.id(), a.kind(), a.stage(), 0, -3500, 0, 3.2, a.r(),
                    a.a(), a.w(), a.coreRate(), a.flashPerMin(), a.baseY(), a.topY(), a.elY(),
                    a.anvilBaseY(), a.anvilTopY(), a.anvilRadius(), 0, 1));
            assertTrue(planned(rotated));
            assertTrue(planned(storm(0, 3380, 1, 0)));
            CloudDistanceFade.set(0);
            assertTrue(planned(storm(0, 5200, 1, 0)));
        } finally {
            CloudDistanceFade.set(saved);
        }
    }
}
