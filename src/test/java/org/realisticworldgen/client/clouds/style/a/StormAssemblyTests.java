package org.realisticworldgen.client.clouds.style.a;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.PackedFace;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.gpu.CloudWorker;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StormAssemblyTests {
    private record Sky(double tick) implements CloudSource {
        public long sourceId() { return 1; }
        public boolean ready() { return true; }
        public void layers(double x, double z, double y, LayerStack out) { out.clear(y); }
        public void cells(double x, double z, double radius, List<CloudCell> out) {}
        public void steeringWind(double x, double z, int group, double[] out) { out[0] = out[1] = 0; }
        public float rainIntensity(double x, double z) { return 0; }
    }

    private static StyleABuild pack(double gap, boolean fine) {
        // Seed 847 EF3, pair +200. Freeze the other inputs so only the
        // underside of the anvil crosses the free tower threshold.
        var cell = new CloudCell(2303374185L, CloudCell.KIND_SUPERCELL, CloudGeometry.STAGE_MATURE,
                -211, 165, 3.4, 1, 877, .31, 19.8, 0, 3.5, 249, 277, 277,
                249 + gap, 277, 287.29, .959365, .282166);
        var view = new SceneSnapshot.View(0, 142, 0, 0, 3520, 192, 192, null, null, null);
        var scene = SceneSnapshot.capture(new Sky(200), view, List.of(), GroundSnapshot.EMPTY, List.of(cell));
        var job = new CloudWorker.Job(CloudWorker.Kind.STORM, CloudWorker.stormKey(cell.id()), null,
                cell, 268, true, 0, 1, scene);
        var mesher = new StyleATileMesher();
        mesher.detail(1, fine);
        var build = mesher.build(job);
        assertEquals(0, mesher.dropped());
        return build;
    }

    @Test void aLidTouchingTheBaseRetainsTheSameStorm() {
        for (boolean fine : new boolean[]{false, true}) {
            var low = pack(0, fine).parts();
            var high = pack(.00464, fine).parts();
            assertEquals(1, low.size(), "dry cell grew a loose shelf");
            assertEquals(1, high.size());
            var before = underside(low.getFirst());
            var after = underside(high.getFirst());
            assertTrue(before.size() > 100);
            int bottom = before.values().stream().mapToInt(Integer::intValue).min().orElseThrow();
            long lower = before.values().stream().filter(y -> y == bottom).count();
            assertTrue(lower < .8 * before.size(), "no relief on the outer flank");
            int shared = 0;
            for (var e : before.entrySet()) {
                if (e.getValue().equals(after.get(e.getKey()))) shared++;
            }
            assertTrue(shared > .99 * Math.max(before.size(), after.size()), "tower jumped at anvil contact");
        }
    }

    private static Map<Integer, Integer> underside(StyleAPart part) {
        assertEquals(StyleAPart.STORM, part.kind());
        var data = ByteBuffer.wrap(part.mesh().body().bytes()).order(ByteOrder.LITTLE_ENDIAN);
        var levels = new HashMap<Integer, Integer>();
        while (data.hasRemaining()) {
            int xyz = data.getInt();
            if (PackedFace.direction(data.getInt()) == StyleAMesher.FACE_DOWN) {
                levels.merge(PackedFace.word0(PackedFace.x(xyz), 0, PackedFace.z(xyz)), PackedFace.y(xyz), Math::min);
            }
        }
        return levels;
    }
}