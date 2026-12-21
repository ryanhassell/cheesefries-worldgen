package org.realisticworldgen.client.clouds.style.a;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.StormVolume;
import org.realisticworldgen.client.clouds.gpu.CloudWorker;
import org.realisticworldgen.client.clouds.style.b.StyleBTileMesher;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SupercellTests {
    private static CloudCell cell(int kind, double w, double u, double v) {
        return new CloudCell(51, kind, CloudGeometry.STAGE_MATURE, 0, 0, 18*u, 18*v, 700, .48,
                w, .001, 6, 280, 555, 555, 518, 555, 1450, u, v);
    }

    private static SupercellProfile profile(CloudCell cell, double ground) {
        return SupercellProfile.of(cell, StormVolume.of(cell), ground);
    }

    @Test void loweringFollowsTheUpdraftAndRespectsTerrain() {
        for (int kind : new int[]{0, 1, 3, 4, 5}) assertNull(profile(cell(kind, 30, 1, 0), 63));
        var c = cell(CloudCell.KIND_SUPERCELL, 30, 1, 0);
        var strong = profile(c, 63);
        assertTrue(strong.maxDrop() > 75);
        assertTrue(profile(cell(c.kind(), 16, 1, 0), 63).maxDrop() < strong.maxDrop() / 2);
        assertEquals(0, profile(cell(c.kind(), 8, 1, 0), 63).maxDrop());
        assertEquals(0, profile(c, 240).maxDrop());
        assertTrue(profile(c, 200).maxDrop() < 32);
    }

    @Test void tailAndAnvilAreAttachedAndRotateWithTheStorm() {
        var p = profile(cell(CloudCell.KIND_SUPERCELL, 28, 1, 0), 63);
        var q = profile(cell(CloudCell.KIND_SUPERCELL, 28, 0, 1), 63);
        double side = p.drop(0, 90) > 0 ? 1 : -1;
        assertTrue(p.drop(0, side * 90) > 55);
        assertEquals(0, p.drop(0, -side * 90));
        for (int x = -210; x <= 15; x += 5) {
            double max = 0;
            for (int z = 0; z < 210; z += 5) {
                double depth = p.drop(x, z * side);
                assertEquals(depth, q.drop(-z * side, x), 1e-6);
                max = Math.max(max, depth);
            }
            assertTrue(max > 8, "tail disconnected at " + x);
        }
        for (int x = 0; x < 1300; x += 10) {
            assertTrue(p.canopy(x, 0) > 10);
            assertEquals(p.canopy(x, 0), q.canopy(0, x), 1e-6);
        }
        assertEquals(0, p.canopy(-300, 0));
    }

    @Test void bothMeshersPackAContinuousFootBelowTheStretchPivot() {
        var c = cell(CloudCell.KIND_SUPERCELL, 28, 1, 0);
        var camera = new SceneSnapshot.View(0, 75, 1000, 0, 6000, 4096, 4096, null, null, null);
        var scene = SceneSnapshot.capture(new Sky(), camera, List.of(), GroundSnapshot.EMPTY, List.of(c));
        var job = new CloudWorker.Job(CloudWorker.Kind.STORM, CloudWorker.stormKey(c.id()), null, c, 1000, true, 0, 1, scene);
        var a = new StyleATileMesher();
        var b = new StyleBTileMesher();
        for (var result : List.of(a.build(job), b.build(job))) {
            assertEquals(2, result.parts().size());
            var tower = result.parts().getFirst();
            var foot = result.parts().getLast();
            assertEquals(StyleAPart.STORM_FOOT, foot.kind());
            assertTrue(tower.stretch() && !foot.stretch() && foot.widenOnly());
            assertEquals(tower.minY(), foot.maxY(), 1e-7);
            assertTrue(foot.minY() < c.baseY() - 55 && foot.minY() > 120);
            assertTrue(tower.maxY() >= c.anvilBaseY());
        }
        assertEquals(0, a.dropped() + b.dropped());
        assertEquals(0, b.farParts());
    }

    private record Sky() implements CloudSource {
        public double tick() { return 0; }
        public long sourceId() { return 1; }
        public boolean ready() { return true; }
        public void layers(double x, double z, double y, LayerStack out) { out.clear(y); }
        public void cells(double x, double z, double radius, List<CloudCell> out) {}
        public void steeringWind(double x, double z, int group, double[] out) { out[0] = out[1] = 0; }
        public float rainIntensity(double x, double z) { return 1; }
    }
}
