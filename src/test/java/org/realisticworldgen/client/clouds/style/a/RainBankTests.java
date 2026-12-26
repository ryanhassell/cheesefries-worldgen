package org.realisticworldgen.client.clouds.style.a;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.SkyTileGrid;
import org.realisticworldgen.client.clouds.map.CloudMap;
import org.realisticworldgen.client.clouds.map.MapLevels;
import org.realisticworldgen.client.clouds.map.MapRules;

import static org.junit.jupiter.api.Assertions.*;

class RainBankTests {
    private static final int MID = CloudSource.GROUP_MID;

    private static final class Bank implements CloudSource {
        public long sourceId() { return 77; }
        public double tick() { return 100; }
        public boolean ready() { return true; }
        public void cells(double x, double z, double r, List<CloudCell> out) {}
        public void steeringWind(double x, double z, int group, double[] out) {}
        public float rainIntensity(double x, double z) { return .8f; }
        public void layers(double x, double z, double ground, LayerStack out) {
            out.clear(ground);
            out.midCover = x < 384 ? 1 : 0;
            out.midBaseY = 120;
            out.midTopY = 320;
            out.nimbostratus = true;
        }
    }

    @Test void liveMeshHasADeepCoreButNoFullHeightExposedFront() {
        var key = new SkyTileGrid.TileKey(MID, 0, 0);
        var view = new SceneSnapshot.View(420, 90, 320, 100, 6000, 2048, 2048, null, null, null);
        var snapshot = SceneSnapshot.capture(new Bank(), view, List.of(key), GroundSnapshot.EMPTY, List.of());
        var mesh = new StyleATileMesher().tileMeshes(snapshot, key).deck();
        assertNotNull(mesh);
        double coreTop = 0;
        int[] side = new int[64 * 64];
        for (int q = 0; q < mesh.count(); q++) {
            double x = mesh.corner(q, 0, 0);
            if (mesh.direction(q) == StyleAMesher.FACE_UP && x < 200) {
                coreTop = Math.max(coreTop, mesh.corner(q, 0, 1));
            }
            if (mesh.direction(q) == StyleAMesher.FACE_EAST && x >= 240 && x <= 540) {
                int i = (int) (Math.min(mesh.corner(q, 0, 2), mesh.corner(q, 1, 2)) / 12);
                side[(int) (x / 12) * 64 + i] += (int) Math.round(mesh.area(q) / 12);
            }
        }
        assertTrue(coreTop >= 316);
        int tallest = java.util.Arrays.stream(side).max().orElseThrow();
        assertTrue(tallest > 0 && tallest < 80, "exposed east face height " + tallest);
    }

    private static void fill(CloudMap map, int tx, double depth) {
        MapRules.pass(map, MID, 0, tx, 0, 100, (group, level, x, z, sample) -> {
            sample.cover = 1;
            sample.scud = true;
            sample.baseY = 119;
            sample.topY = 119 + depth;
            return true;
        });
    }

    @Test void joiningNegativeAndPositiveTilesDoesNotTaperTheSeamOrEditSharedData() {
        var map = new CloudMap(77, 0, 0);
        map.recentre(MID, 0, 0);
        fill(map, -1, 200);
        int[] original = map.copyTile(MID, 0, -1, 0).wordsCopy();
        int[] exposed = original.clone();
        int edge = 32 * 64 + 63;
        long initial = RainBank.border(map, 0, -1, 0);
        assertTrue(RainBank.shape(exposed, map, 0, -1, 0));
        assertTrue(MapLevels.top(exposed[edge]) - MapLevels.base(exposed[edge]) < 16);
        assertTrue(MapLevels.isScud(exposed[edge]));
        fill(map, 0, 200);
        assertNotEquals(initial, RainBank.border(map, 0, -1, 0));
        long before = map.fingerprint();
        for (int tx : new int[]{0, -1, -1, 0}) {
            int[] copy = map.copyTile(MID, 0, tx, 0).wordsCopy();
            assertTrue(RainBank.shape(copy, map, 0, tx, 0));
            assertEquals(original[edge], copy[tx < 0 ? edge : edge - 63]);
        }
        assertEquals(before, map.fingerprint());
        assertArrayEquals(original, map.copyTile(MID, 0, -1, 0).wordsCopy());
    }

    @Test void thinMidDeckIsUntouched() {
        var map = new CloudMap(77, 0, 0);
        map.recentre(MID, 0, 0);
        fill(map, 0, 36);
        int[] words = map.copyTile(MID, 0, 0, 0).wordsCopy();
        assertTrue(MapLevels.isOn(words[0]));
        assertFalse(RainBank.shape(words, map, 0, 0, 0));
        assertArrayEquals(words, map.copyTile(MID, 0, 0, 0).wordsCopy());
    }
}
