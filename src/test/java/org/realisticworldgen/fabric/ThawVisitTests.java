package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ThawVisitTests {
    private static final long WEST = ChunkPos.pack(-1, 7);
    private static final long EAST = ChunkPos.pack(0, 7);

    @Test void powderRetriesCannotStripGeneratedSnowOnJustOneSide() {
        for (var order : List.of(List.of(WEST, EAST), List.of(EAST, WEST))) {
            var visits = new SurfaceWeatherThawService.Visits();
            for (long key : order) visits.request(key, true);
            var checks = new HashMap<Long, Integer>();
            var melts = new HashMap<Long, Integer>();
            for (int tick = 0; tick < 6; tick++) {
                var seen = new HashSet<Long>();
                visits.tick(List.of(), (x, z, generated) -> {
                    long key = ChunkPos.pack(x, z);
                    assertTrue(seen.add(key));
                    if (generated) melts.merge(key, 1, Integer::sum);
                    return checks.merge(key, 1, Integer::sum) < 3 && key == WEST;
                });
            }
            assertEquals(3, checks.get(WEST));
            assertEquals(1, checks.get(EAST));
            assertEquals(1, melts.get(WEST));
            assertEquals(1, melts.get(EAST));
        }
    }

    @Test void firstLoadAndActiveMaintenanceShareOneTurnPerSweep() {
        var visits = new SurfaceWeatherThawService.Visits();
        visits.request(WEST, true);
        visits.request(EAST, true);
        var turns = new HashMap<Long, Integer>();
        for (int sweep = 1; sweep <= 4; sweep++) {
            for (int tick = 0; tick < 2; tick++) {
                // A join can refresh an existing view at any point.
                visits.request(WEST, false);
                visits.request(EAST, false);
                var seen = new HashSet<Long>();
                visits.tick(List.of(EAST, WEST), (x, z, generated) -> {
                    long key = ChunkPos.pack(x, z);
                    assertTrue(seen.add(key));
                    if (generated) turns.merge(key, 1, Integer::sum);
                    return key == EAST;
                });
            }
            assertEquals(sweep, turns.get(WEST));
            assertEquals(sweep, turns.get(EAST));
        }
    }

    @Test void retriesJoinsAndUnloadsRespectTheBudgetAndWorldBoundary() {
        var visits = new SurfaceWeatherThawService.Visits();
        visits.request(EAST, false);
        visits.request(WEST, true);
        visits.forget(WEST);
        visits.tick(List.of(), (x, z, generated) -> {
            assertEquals(EAST, ChunkPos.pack(x, z));
            assertFalse(generated);
            return false;
        });
        var active = new ArrayList<Long>();
        for (int i = 0; i < 1201; i++) active.add(ChunkPos.pack(i, -1));
        var generated = new HashSet<Long>();
        for (int i = 0; i < 601; i++) {
            var checks = new HashSet<Long>();
            visits.tick(active, (x, z, turn) -> {
                long key = ChunkPos.pack(x, z);
                assertTrue(checks.add(key));
                if (turn) assertTrue(generated.add(key));
                return x < 2;
            });
            assertTrue(checks.size() <= 4);
        }
        assertEquals(new HashSet<>(active), generated);
    }
}
