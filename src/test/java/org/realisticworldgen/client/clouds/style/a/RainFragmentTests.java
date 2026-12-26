package org.realisticworldgen.client.clouds.style.a;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.SceneSnapshot;
import org.realisticworldgen.client.clouds.SkyTileGrid;
import org.realisticworldgen.client.clouds.gpu.CloudWorker;
import org.realisticworldgen.client.clouds.map.CloudMap;
import org.realisticworldgen.client.clouds.map.MapLevels;
import org.realisticworldgen.client.clouds.map.MapRules;

import static org.junit.jupiter.api.Assertions.*;

class RainFragmentTests {
    private static final int MID = CloudSource.GROUP_MID;
    private static final long SKY = -6367910679942711385L;

    private static int[] mesh(CloudMap map, int x, int z) {
        var copy = map.copyTile(MID, 0, x, z).wordsCopy();
        assertTrue(RainBank.shape(copy, map, 0, x, z));
        return copy;
    }

    @Test void catchUpAcrossTheWestRimDefersSinglesAndPairsUntilNeighboursArrive() {
        var map = new CloudMap(SKY, 0, 0);
        map.recentre(MID, -9590, -10823);
        for (int t = 0; t <= 400; t += 40) {
            boolean rain = t >= 160;
            MapRules.pass(map, MID, 0, -12, -15, 632460 + t, (g, l, x, z, s) -> {
                s.cover = 1;
                s.baseY = 123;
                s.topY = 335;
                return rain;
            });
            if (t != 320 && t != 400) continue;
            int[] original = map.copyTile(MID, 0, -12, -15).wordsCopy();
            int[] shaped = mesh(map, -12, -15);
            for (int z : new int[]{-902, -900, -899, -897}) {
                int p = (z + 960) * 64;
                assertTrue(MapLevels.isOn(original[p]));
                if (t == 320) {
                    assertFalse(MapLevels.isOn(original[p + 1]));
                    assertFalse(MapLevels.isOn(shaped[p]), "unsupported rain at " + z);
                } else {
                    assertTrue(MapLevels.isOn(shaped[p]), "joined rain still missing");
                }
            }
            assertArrayEquals(original, map.copyTile(MID, 0, -12, -15).wordsCopy());
        }
    }

    @Test void straightFragmentsAgreeAcrossTilesAndThinJoinsSurvive() {
        var map = new CloudMap(SKY, 0, 0);
        map.recentre(MID, 0, 0);
        for (int tx : new int[]{-1, 0}) {
            MapRules.pass(map, MID, 0, tx, 0, 100, (g, l, x, z, s) -> {
                int i = (int) Math.floor(x / 12), j = (int) Math.floor(z / 12);
                s.cover = 1;
                s.baseY = 119;
                s.topY = j == 25 && i == 1 ? 151 : 327;
                return i >= -2 && (j == 5 && i < 2 || j == 15 && i < 3 || j == 25 && i < 2);
            });
        }
        long before = map.fingerprint();
        for (int tx : new int[]{0, -1, -1, 0}) {
            int[] w = mesh(map, tx, 0);
            int i = tx == 0 ? 0 : 63;
            assertFalse(MapLevels.isOn(w[5 * 64 + i]));
            int lip = w[15 * 64 + i];
            assertTrue(MapLevels.isOn(lip));
            assertTrue(MapLevels.top(lip) - MapLevels.base(lip) <= 3);
            assertTrue(MapLevels.isOn(w[25 * 64 + i]));
            if (tx == 0) {
                assertEquals(map.wordAt(MID, 0, 1, 25), w[25 * 64 + 1]);
                assertTrue(MapLevels.base(w[25 * 64]) < MapLevels.top(w[25 * 64 + 1]));
            }
        }
        assertEquals(before, map.fingerprint());
    }

    @Test void anEmptyTileMustNoticeWhenItsNeighboursAloneProvideSupport() {
        var map = new CloudMap(SKY, 0, 0);
        map.recentre(MID, 0, 0);
        MapRules.pass(map, MID, 0, 0, 0, 100, (g, l, x, z, s) -> {
            s.cover = 1;
            s.baseY = 119;
            s.topY = 327;
            return x < 12 && z < 24;
        });
        var mesher = new StyleATileMesher(null, map);
        var key = new SkyTileGrid.TileKey(MID, 0, 0);
        var v = new SceneSnapshot.View(0, 100, 0, 100, 6000, 2048, 2048, null, null, null);
        var src = overcast();
        var snap = SceneSnapshot.capture(src, v, List.of(key), GroundSnapshot.EMPTY, List.of());
        var job = new CloudWorker.Job(CloudWorker.Kind.TILE, SkyTileGrid.id(key), key, null, 0, true, 100, 1, snap);
        assertTrue(mesher.build(job).parts().isEmpty());
        assertFalse(mesher.tileDirty(job.key()));
        var other = new SkyTileGrid.TileKey(MID, -1, 0);
        mesher.prime(SceneSnapshot.capture(src, v, List.of(other), GroundSnapshot.EMPTY, List.of()), other);
        mesher.build(new CloudWorker.Job(CloudWorker.Kind.MAP, 0, null, null, 0, false, 100, 1, snap));
        assertTrue(mesher.tileDirty(job.key()));
        assertFalse(mesher.build(job).parts().isEmpty());
    }

    private CloudSource overcast() {
        return new CloudSource() {
            public long sourceId() { return SKY; }
            public double tick() { return 100; }
            public boolean ready() { return true; }
            public void cells(double x, double z, double r, List<CloudCell> out) {}
            public void steeringWind(double x, double z, int g, double[] out) {}
            public float rainIntensity(double x, double z) { return 0; }
            public void layers(double x, double z, double y, LayerStack s) {
                s.clear(y);
                s.midCover = 1;
                s.midBaseY = 120;
                s.midTopY = 328;
                s.nimbostratus = true;
            }
        };
    }

    private StyleAPart bank(int west) {
        var map = new CloudMap(SKY, 0, 0);
        map.recentre(MID, 0, 0);
        MapRules.pass(map, MID, 0, 0, 0, 100, (g, l, x, z, s) -> {
            s.cover = 1;
            s.baseY = 119;
            s.topY = 327;
            return x >= west * 12 && x < 360 && z >= 60 && z < 480;
        });
        var key = new SkyTileGrid.TileKey(MID, 0, 0);
        var view = new SceneSnapshot.View(0, 100, 0, 100, 6000, 2048, 2048, null, null, null);
        var snap = SceneSnapshot.capture(overcast(), view, List.of(key), GroundSnapshot.EMPTY, List.of());
        var job = new CloudWorker.Job(CloudWorker.Kind.TILE, SkyTileGrid.id(key), key, null, 0, true, 100, 1, snap);
        return new StyleATileMesher(null, map).build(job).parts().getFirst();
    }

    @Test void retreatingEdgeKeepsOutgoingFacesForTheDissolve() {
        var before = bank(4);
        var after = bank(5);
        assertEquals(12, after.minX() - before.minX());
        var diff = LiveHandOver.diff(before.mesh(), null, after.mesh());
        assertNotNull(diff);
        assertEquals(0, diff.dropped());
        assertTrue(diff.removed() > 0);
        assertEquals(before.faces(), diff.kept() + diff.removed());
    }

    @Test void aTwoByTwoWestRimPatchGrowsInWidthBeforeTakingFullDepth() {
        var map = new CloudMap(SKY, 0, 0);
        map.recentre(MID, -9590, -10823);
        // A 24-block wide island straddling the two 6328_nearer MID tiles.
        for (int tx : new int[]{-12, -13}) {
            MapRules.pass(map, MID, 0, tx, -15, 632760, (g, l, x, z, s) -> {
                int i = (int) Math.floor(x / 12), j = (int) Math.floor(z / 12);
                s.cover = 1;
                s.baseY = 243;
                s.topY = 471;
                return i >= -769 && i <= -768 && j >= -899 && j <= -898;
            });
        }
        long before = map.fingerprint();
        for (int tx : new int[]{-13, -12, -12, -13}) {
            int[] shaped = mesh(map, tx, -15);
            int col = tx == -13 ? 63 : 0;
            for (int row : new int[]{61, 62}) {
                int w = shaped[row * 64 + col];
                assertTrue(MapLevels.isOn(w));
                assertTrue(MapLevels.top(w) - MapLevels.base(w) <= 6);
                assertTrue(MapLevels.base(w) <= 89 && MapLevels.top(w) > 89);
            }
        }
        assertEquals(before, map.fingerprint());
    }

    @Test void raggedBankAcrossFourTilesKeepsEveryColumnButNoTallCorners() {
        var map = new CloudMap(SKY, 0, 0);
        map.recentre(MID, -9590, -10823);
        // Incoming footprint in the 6328_nearer daytime replay, west to east.
        String[] rows = {".###", ".###", "#.##", "####", "####"};
        for (int tx : new int[]{-13, -12}) for (int tz : new int[]{-15, -14}) {
            MapRules.pass(map, MID, 0, tx, tz, 632760, (g, l, x, z, s) -> {
                int i = (int) Math.floor(x / 12) + 771, j = (int) Math.floor(z / 12) + 900;
                s.cover = 1;
                s.baseY = 247;
                s.topY = 467;
                return i >= 0 && i < 4 && j >= 0 && j < rows.length && rows[j].charAt(i) == '#';
            });
        }
        int columns = 0;
        for (int tx : new int[]{-12, -13}) for (int tz : new int[]{-14, -15}) {
            for (int w : mesh(map, tx, tz)) {
                if (!MapLevels.isOn(w)) continue;
                columns++;
                assertTrue(MapLevels.top(w) - MapLevels.base(w) <= 9);
                assertTrue(MapLevels.base(w) <= 89 && MapLevels.top(w) > 89);
            }
        }
        assertEquals(17, columns);
    }

    @Test void aSupportedRimAcrossBothSeamsKeepsItsNormalRoll() {
        var map = new CloudMap(SKY, 0, 0);
        map.recentre(MID, 0, 0);
        for (int tx : new int[]{-1, 0}) for (int tz : new int[]{-1, 0}) {
            MapRules.pass(map, MID, 0, tx, tz, 100, (g, l, x, z, s) -> {
                s.cover = 1;
                s.baseY = 243;
                s.topY = 471;
                return x >= -12 && x < 24 && z >= -12 && z < 24;
            });
        }
        for (int tx : new int[]{0, -1}) for (int tz : new int[]{0, -1}) {
            int[] w = mesh(map, tx, tz);
            int corner = w[(tz == -1 ? 63 : 1) * 64 + (tx == -1 ? 63 : 1)];
            assertTrue(MapLevels.top(corner) - MapLevels.base(corner) > 6);
        }
    }
}
