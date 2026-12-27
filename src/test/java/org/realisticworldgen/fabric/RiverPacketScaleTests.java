package org.realisticworldgen.fabric;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.RiverCurrentPackets.*;

class RiverPacketScaleTests {
    private static final Sample WEST = new Sample(255, .6f, .8f, .105f, 60, 62, 238, 21);
    private static final Sample EAST = new Sample(240, .6f, .8f, .105f, 60, 62, 238, 21);
    private static final Sample OTHER = new Sample(241, .6f, .8f, .105f, 60, 62, 0, 22);

    private static Hit bank(int x, Sample... columns) {
        return new Hit(key(x, -1), x, -1, List.of(columns));
    }

    @Test void retainedReachSurvivesPartialSendButNewPlayerOrRevisionUsesFreshScales() {
        var observed = new HashMap<Long, Map<Long, Double>>();
        var west = bank(-1, WEST);
        var east = bank(0, EAST, OTHER);
        var sent = replacements(null, List.of(west), observed, key -> 1);
        var left = sent.getFirst().columns().getFirst();
        assertEquals(encode(WEST, 1), left);

        var later = replacements(null, List.of(east), observed, key -> {
            assertEquals(22, key, "already-visible reach must keep its published scale");
            return .375;
        });
        assertEquals(List.of(encode(EAST, 1), encode(OTHER, .375)), later.getFirst().columns());
        assertEquals(left.encodedSpeed(), later.getFirst().columns().getFirst().encodedSpeed());

        // Revisions, level changes and new observers begin without retained chunks.
        var fresh = new HashMap<Long, Map<Long, Double>>();
        var lookups = new AtomicInteger();
        var refreshed = replacements(null, List.of(west, east), fresh, key -> {
            lookups.incrementAndGet();
            return .375;
        });
        assertEquals(2, lookups.get());
        assertEquals(encode(WEST, .375), refreshed.getFirst().columns().getFirst());
        assertEquals(encode(EAST, .375), refreshed.getLast().columns().getFirst());
        assertNotEquals(left.encodedSpeed(), refreshed.getFirst().columns().getFirst().encodedSpeed());
        assertEquals(1., observed.get(west.key()).get(21L));
        assertEquals(.375, fresh.get(west.key()).get(21L));
    }

    @Test void pondWithdrawsItsLastColumnAndOnlyVisibleScalesSurvive() {
        var level = new Object();
        var observed = new HashMap<Long, Map<Long, Double>>();
        var west = bank(-1, WEST);
        var east = bank(0, EAST, OTHER);
        var dry = bank(1);
        try {
            replacements(level, List.of(west, east), observed, key -> 1);
            long[] floors = {BlockPos.asLong(-1, 59, -1), BlockPos.asLong(0, 59, -1)};
            StandingWater.add(level, floors);
            observed.keySet().removeAll(StandingWater.drainChanges(level));
            var pond = replacements(level, List.of(west, east, dry), observed, key -> {
                assertEquals(22, key);
                return .5;
            });
            assertEquals(2, pond.size());
            assertTrue(pond.getFirst().columns().isEmpty());
            assertTrue(observed.get(west.key()).isEmpty());
            assertTrue(observed.get(dry.key()).isEmpty());
            assertEquals(Map.of(22L, .5), observed.get(east.key()));
            assertEquals(List.of(encode(OTHER, .5)), pond.getLast().columns());
            StandingWater.remove(level, floors, 59);
            observed.keySet().removeAll(StandingWater.drainChanges(level));
            var restored = replacements(level, List.of(west, east), observed, key -> 0);
            assertEquals(encode(WEST, 0), restored.getFirst().columns().getFirst());
            assertEquals(encode(EAST, 0), restored.getLast().columns().getFirst());
        } finally {
            StandingWater.clear(level);
            StandingWater.drainChanges(level);
        }
    }
}
