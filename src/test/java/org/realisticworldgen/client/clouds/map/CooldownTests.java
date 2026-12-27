package org.realisticworldgen.client.clouds.map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CooldownTests {
    private static final int PERIOD = 20 * (MapLevels.STAMP_MASK + 1);
    private static final MapRules.Target CLEAR = (g, l, x, z, out) -> false;
    private static final MapRules.Target BANK = (g, l, x, z, out) -> {
        out.cover = 1;
        out.baseY = 220;
        out.topY = 320;
        out.precipitating = true;
        return true;
    };

    @Test void oldClearCellsCannotRegainCooldownAndRecentFlipsStillWait() {
        var map = new CloudMap(847, 0, 0);
        map.recentre(1, 384, 384);
        MapRules.pass(map, 1, 0, 0, 0, 0, CLEAR);
        map.drainDirty((key, changes) -> {});
        // Skip through quiet periods in hour-long steps. No change merits a rebuild.
        int onset = PERIOD - 400;
        for (int t : new int[]{72000, 144000, 216000, 288000, onset - 40}) {
            assertEquals(0, MapRules.pass(map, 1, 0, 0, 0, t, CLEAR).flips());
            assertEquals(0, map.dirtyCount());
        }
        assertEquals(0, MapRules.pass(map, 1, 0, 0, 0, onset, BANK).flips());
        assertEquals(4096, MapRules.pass(map, 1, 0, 0, 0, onset + 40, BANK).flips());
        for (int t = onset + 80; t < onset + 640; t += 40) {
            assertEquals(0, MapRules.pass(map, 1, 0, 0, 0, t, CLEAR).flips());
        }
        assertTrue(MapRules.pass(map, 1, 0, 0, 0, onset + 640, CLEAR).flips() > 0);
    }

    @Test void aNeighbourClampedHeightCannotKeepAnExpiredCooldown() {
        var map = new CloudMap(847, 0, 0);
        map.recentre(1, 384, 384);
        MapRules.pass(map, 1, 0, 0, 0, 0, BANK);
        MapRules.Target ridge = (g, l, x, z, out) -> {
            BANK.sample(g, l, x, z, out);
            if (x < 12) out.topY += 48;
            return true;
        };
        // One layer can rise. The other columns then hold it there.
        assertEquals(64, MapRules.pass(map, 1, 0, 0, 0, 400, ridge).heightSteps());
        map.drainDirty((key, changes) -> {});
        int onset = PERIOD - 400;
        for (int t : new int[]{81920, 163840, 245760, onset - 40}) {
            assertEquals(0, MapRules.pass(map, 1, 0, 0, 0, t, ridge).heightSteps());
            assertEquals(0, map.dirtyCount());
        }
        int cleared = 0;
        for (int t = onset; t <= onset + 320; t += 40) {
            cleared += MapRules.pass(map, 1, 0, 0, 0, t, CLEAR).flips();
        }
        assertEquals(4096, cleared);
    }

    @Test void aRealNewBankKeepsItsCooldownAcrossTheCounterBoundary() {
        var map = new CloudMap(847, 0, 0);
        map.recentre(1, 384, 384);
        MapRules.pass(map, 1, 0, 0, 0, PERIOD - 120, CLEAR);
        MapRules.pass(map, 1, 0, 0, 0, PERIOD - 80, BANK);
        assertEquals(4096, MapRules.pass(map, 1, 0, 0, 0, PERIOD - 40, BANK).flips());
        for (int t = PERIOD; t < PERIOD + 560; t += 40) {
            assertEquals(0, MapRules.pass(map, 1, 0, 0, 0, t, CLEAR).flips());
        }
        assertTrue(MapRules.pass(map, 1, 0, 0, 0, PERIOD + 560, CLEAR).flips() > 0);
    }

    @Test void aSingleJumpCannotLockAnEstablishedClearTileOrSpendTheNextRealCooldown() {
        var map = new CloudMap(847, 0, 0);
        map.recentre(1, 384, 384);
        MapRules.pass(map, 1, 0, 0, 0, 0, CLEAR);
        map.drainDirty((key, changes) -> {});
        int jump = PERIOD - 400;
        // Elapsed seconds plus the initial 30-second credit look just ten seconds old.
        assertEquals(0, MapRules.pass(map, 1, 0, 0, 0, jump, CLEAR).resets());
        assertEquals(0, map.dirtyCount());
        assertEquals(0, MapRules.pass(map, 1, 0, 0, 0, jump + 40, BANK).flips());
        assertEquals(4096, MapRules.pass(map, 1, 0, 0, 0, jump + 80, BANK).flips());
        for (int t = jump + 120; t < jump + 680; t += 40) {
            assertEquals(0, MapRules.pass(map, 1, 0, 0, 0, t, CLEAR).flips());
        }
        assertTrue(MapRules.pass(map, 1, 0, 0, 0, jump + 680, CLEAR).flips() > 0);
    }

    @Test void jumpWhileTheRimIsClampedRetiresOnlyExpiredStamps() {
        var map = new CloudMap(847, 0, 0);
        map.recentre(1, 384, 384);
        MapRules.pass(map, 1, 0, 0, 0, 0, BANK);
        MapRules.Target ridge = (g, l, x, z, out) -> {
            BANK.sample(g, l, x, z, out);
            if (x < 12) out.topY += 48;
            return true;
        };
        assertEquals(64, MapRules.pass(map, 1, 0, 0, 0, 400, ridge).heightSteps());
        map.drainDirty((key, changes) -> {});
        int jump = 2 * PERIOD - 600;
        var held = MapRules.pass(map, 1, 0, 0, 0, jump, ridge);
        assertEquals(0, held.heightSteps());
        assertEquals(0, held.flips());
        assertEquals(0, map.dirtyCount());
        int cleared = 0;
        for (int t = jump + 40; t <= jump + 400; t += 40) {
            cleared += MapRules.pass(map, 1, 0, 0, 0, t, CLEAR).flips();
        }
        assertEquals(4096, cleared);
    }
}
