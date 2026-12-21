package org.realisticworldgen.client.clouds.gpu;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.style.a.StyleABuild;
import org.realisticworldgen.client.clouds.style.a.StyleATileMesher;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StormRiseTests {
    private record Sky(double tick, CloudCell cell, boolean live) implements CloudSource {
        public long sourceId() { return 1; }
        public boolean ready() { return true; }
        public void layers(double x, double z, double y, LayerStack out) { out.clear(y); }
        public void cells(double x, double z, double radius, List<CloudCell> out) { out.add(cell); }
        public void steeringWind(double x, double z, int group, double[] out) { out[0] = out[1] = 0; }
        public float rainIntensity(double x, double z) { return 0; }
    }

    private static CloudCell cell(int kind, int stage, double r, double z) {
        return new CloudCell(847, kind, stage, 0, z, 1.6, 0, r, .30, 34, .004 * r / 500, 0,
                271 - .036 * r, 527, 527, 486, 527, .272 * r, 1, 0);
    }

    private static List<StyleABuild> cycle(CloudWorker<StyleABuild> worker, int tick, CloudCell cell, boolean live) {
        var camera = new SceneSnapshot.View(0, 142, 0, tick, 3200, 192, 192, null, null, null);
        worker.cycle(new Sky(tick, cell, live), camera, GroundSnapshot.EMPTY);
        var builds = new ArrayList<StyleABuild>();
        worker.drain(r -> {
            if (r.job().kind() == CloudWorker.Kind.STORM) builds.add(r.output());
        });
        return builds;
    }

    private static CloudWorker<StyleABuild> worker() {
        var mesher = new StyleATileMesher();
        return new CloudWorker<>(j -> j.cell() == null ? null : mesher.build(j), Runnable::run);
    }

    @Test void growingStormGetsOneIntermediateMeshEvenIfTheFirstWasEmpty() {
        for (int kind : new int[]{CloudCell.KIND_THUNDER, CloudCell.KIND_SUPERCELL, CloudCell.KIND_COMMANDED}) {
            try (var worker = worker()) {
                int stage = kind == CloudCell.KIND_SUPERCELL ? CloudGeometry.STAGE_MATURE : CloudGeometry.STAGE_TOWERING;
                var first = cycle(worker, 305, cell(kind, stage, 25, 400), true);
                assertTrue(first.getFirst().parts().isEmpty());
                assertTrue(cycle(worker, 310, cell(kind, stage, 50, 400), true).isEmpty());
                assertTrue(cycle(worker, 325, cell(kind, stage, 125, 400), true).isEmpty());
                var next = cycle(worker, 345, cell(kind, stage, 225, 400), true);
                assertEquals(1, next.size(), "missed growing cell " + kind);
                assertFalse(next.getFirst().parts().isEmpty());
                for (int tick = 365; tick <= 405; tick += 20) {
                    assertTrue(cycle(worker, tick, cell(kind, stage, 5 * (tick - 300), 400), true).isEmpty());
                }
                assertEquals(1, cycle(worker, 425, cell(kind, stage, 500, 400), true).size());
                assertEquals(0, worker.failures());
            }
        }
    }

    private static void checkInterval(boolean live, int stage, int distance, double from, double to, int expected) {
        try (var worker = worker()) {
            int kind = CloudCell.KIND_THUNDER;
            var initial = cell(kind, stage, from, distance);
            var changed = cell(kind, stage, to, distance);
            assertEquals(1, cycle(worker, 0, initial, live).size());
            assertTrue(cycle(worker, 20, changed, live).isEmpty());
            assertEquals(expected, cycle(worker, 40, changed, live).size());
        }
    }

    @Test void onlyAConfirmedNearDoublingBringsTheFirstLiveRebuildForward() {
        int up = CloudGeometry.STAGE_TOWERING;
        checkInterval(true, up, 400, 50, 50, 0);
        checkInterval(true, up, 400, 50, 25, 0);
        checkInterval(true, up, 400, 50, 99, 0);
        checkInterval(true, up, 400, 50, 100, 1);
        checkInterval(true, up, 400, 500, 1000, 0);
        checkInterval(true, CloudGeometry.STAGE_DISSIPATING, 400, 50, 100, 0);
        checkInterval(true, up, 5500, 50, 100, 0);
        checkInterval(false, up, 400, 50, 50, 1); // static sources already use 40 ticks
    }
}
