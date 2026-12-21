package org.realisticworldgen.client.clouds.style.a;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.gpu.CloudWorker;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CommandedCloudTests {
    private static StyleABuild mesh(double depth, boolean low) {
        // Stable air, 452 ticks past the initial 15% age. EL - anvil thickness is below the base.
        var c = new CloudCell(439209428, CloudCell.KIND_COMMANDED, CloudGeometry.STAGE_TOWERING, 22.5, 0,
                4.6, 0, 694, .184, 9.3, 0, .125, 218.125, 218.125 + depth, 218.125 + depth,
                218.125, 218.125 + depth, 0, 1, 0);
        var view = new SceneSnapshot.View(c.x(), 150, -320, 0, 3200, 4096, 4096, null, null, null);
        var scene = SceneSnapshot.capture(new Sky(), view, List.of(), GroundSnapshot.EMPTY, List.of(c));
        var job = new CloudWorker.Job(CloudWorker.Kind.STORM, CloudWorker.stormKey(c.id()), null, c, 320, true, 0, 1, scene);
        var m = new StyleATileMesher();
        m.detail(low ? .5 : 1, false);
        var result = m.build(job);
        assertEquals(0, m.dropped());
        return result;
    }

    @Test void beforeTheAnvilTheCrownCanUseTheWholeShallowColumn() {
        for (boolean low : new boolean[]{false, true}) {
            var parts = mesh(24, low).parts();
            assertEquals(1, parts.size(), "no loose shelf");
            var tower = parts.getFirst();
            assertEquals(StyleAPart.STORM, tower.kind());
            assertTrue(tower.maxY() >= 238 && tower.maxY() <= 247);
            assertTrue(tower.maxX() - tower.minX() < 250, "no rain disk");
            assertEquals(low ? 8 : 4, tower.mesh().cellY());
        }
    }

    @Test void collapsedColumnDoesNotDrawAnOrphanShelf() {
        assertTrue(mesh(0, false).parts().isEmpty());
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
