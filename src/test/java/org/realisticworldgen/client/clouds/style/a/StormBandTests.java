package org.realisticworldgen.client.clouds.style.a;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.gpu.CloudWorker;
import org.realisticworldgen.client.clouds.gpu.TileStore;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StormBandTests {
    private record Sky(double tick) implements CloudSource {
        public long sourceId() { return 1; }
        public boolean ready() { return true; }
        public void layers(double x, double z, double y, LayerStack out) { out.clear(y); }
        public void cells(double x, double z, double radius, List<CloudCell> out) {}
        public void steeringWind(double x, double z, int group, double[] out) { out[0] = out[1] = 0; }
        public float rainIntensity(double x, double z) { return 1; }
    }

    private static StyleABuild capture(int tick, double growth) {
        // Four seconds at 1.6 m/s moves neither a whole X nor a whole Z voxel.
        double vx = 1.6 * .966, vz = 1.6 * .259;
        var cell = new CloudCell(439209428, CloudCell.KIND_SUPERCELL, CloudGeometry.STAGE_MATURE,
                -301.5 + vx * tick / 20, 312.5 + vz * tick / 20, vx, vz, 1050 + growth, .48, 28, .002,
                6, 258, 518, 530, 483, 518, 1470, .966, .259);
        var view = new SceneSnapshot.View(0, 142, 0, 0, 4400, 4096, 4096, null, null, null);
        var scene = SceneSnapshot.capture(new Sky(tick), view, List.of(), GroundSnapshot.EMPTY, List.of(cell));
        var job = new CloudWorker.Job(CloudWorker.Kind.STORM, CloudWorker.stormKey(cell.id()), null,
                cell, 440, true, 0, 1, scene);
        var mesher = new StyleATileMesher();
        mesher.detail(1, false);
        var build = mesher.build(job);
        assertEquals(0, mesher.dropped());
        assertEquals(2, build.parts().size());
        return build;
    }

    private static StyleAObjects.View view(long tick) {
        return new StyleAObjects.View(0, 142, 0, tick, tick, null, null, null, 4096, 4096, 1, null);
    }

    @Test void onlyRealGrowthChangesThePackedSurface() {
        var start = capture(0, 0).parts();
        var moved = capture(80, 0).parts();
        var grown = capture(80, 8).parts();
        for (int i = 0; i < 2; i++) {
            var a = start.get(i);
            var b = moved.get(i);
            assertArrayEquals(a.mesh().body().bytes(), b.mesh().body().bytes());
            assertEquals(4 * 1.6 * .966, b.minX() - a.minX(), 1e-8);
            assertEquals(4 * 1.6 * .259, b.maxZ() - a.maxZ(), 1e-8);
        }
        assertFalse(Arrays.equals(moved.getFirst().mesh().body().bytes(), grown.getFirst().mesh().body().bytes()));
    }

    @Test void outgoingAndIncomingFacesSharePlacementAndTextureThroughTheLiveFade() {
        var objects = new StyleAObjects<byte[]>();
        var store = new TileStore<byte[]>();
        var gpu = new TileStore.Gpu<byte[]>() {
            public byte[] create(String label, long capacity) { return new byte[Math.toIntExact(capacity)]; }
            public void write(byte[] buffer, byte[] data, int length) { System.arraycopy(data, 0, buffer, 0, length); }
            public void close(byte[] buffer) {}
        };
        objects.live(true);
        for (int tick : new int[]{0, 80}) {
            objects.frame(view(tick), store, gpu);
            objects.accept(capture(tick, 0), store, gpu);
            assertEquals(2, store.drain(gpu, TileStore.BUDGET_LOW, tick));
            objects.frame(view(tick), store, gpu);
        }
        var draws = objects.frame(view(104), store, gpu);
        assertEquals(4, draws.size());
        for (int kind : new int[]{StyleAPart.STORM, StyleAPart.STORM_FOOT}) {
            var a = draws.stream().filter(d -> d.kind() == kind && d.complement()).findFirst().orElseThrow();
            var b = draws.stream().filter(d -> d.kind() == kind && !d.complement()).findFirst().orElseThrow();
            assertEquals(25f / 64, b.alpha());
            assertEquals(b.alpha(), a.alpha());
            assertEquals(1f, a.upper());
            assertTrue(a.model().equals(b.model(), 1e-4f));
            assertEquals(a.cellX(), b.cellX());
            assertEquals(a.cellZ(), b.cellZ());
        }
        assertEquals(2, objects.frame(view(141), store, gpu).size());
    }
}
