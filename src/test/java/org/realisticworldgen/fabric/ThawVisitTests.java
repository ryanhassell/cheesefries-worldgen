package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SeasonalTemperature;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.season.SeasonCalendar;

import static org.junit.jupiter.api.Assertions.*;

class ThawVisitTests {
    private static final long WEST = ChunkPos.pack(-1, 7);
    private static final long EAST = ChunkPos.pack(0, 7);

    @Test void aWarmReplayStepBetweenTwoColdNightsCannotStripAnEarlyChunk() {
        var model = new PlanetModel(847, new PlanetConfig(4096, 32, 8, .7, 1, .45, 63,
                PlanetConfig.Topology.BOUNDED, true));
        var calendar = SeasonCalendar.identity().forPlay(0);
        var policy = WeatherClockService.POLICY;
        var source = new WeatherClock.Source(1, 2, 847, 243);
        long day = Year.TICKS_A_DAY, start = 4 * day + 18_000;
        var state = WeatherClock.initial(policy, source, start, 0);
        int cell = model.grid.cellAt(64, -1600);
        double lapse = ThermometerReading.elevationAboveClimate(model, cell, 82)
                * PlanetModel.LAPSE_PER_METRE * SeasonalTemperature.CELSIUS_PER_MODEL_UNIT;
        assertTrue(SurfaceWeatherThawService.thermalHistory(model, cell, start, 0, 0, calendar).current() < lapse);
        int warmSteps = 0;
        boolean warm;
        for (int i = 1; ; i++) {
            assertTrue(i <= 24, "one day must drain under the current work cap");
            state = WeatherClock.advance(policy, source, state, start + day + i - 1, i).state();
            long now = state.processedWeatherTick() / 20 * 20;
            var h = SurfaceWeatherThawService.thermalHistory(model, cell, now,
                    WeatherClock.sunOffsetTicks(state), 0, calendar);
            warm = SurfaceWeatherThawService.settledGeneratedWarmth(now - now % day,
                    h.current() - lapse, h.previous() - lapse, h.before() - lapse);
            if (state.pendingTicks() == 0) break;
            if (warm) {
                warmSteps++;
                assertFalse(SurfaceWeatherThawService.generatedThawTurn(true, state.pendingTicks()));
            }
        }
        assertTrue(warmSteps > 0);
        assertFalse(warm, "the late visit is cold");
        assertTrue(SurfaceWeatherThawService.generatedThawTurn(true, 0));
        assertFalse(SurfaceWeatherThawService.generatedThawTurn(false, 0));
    }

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

    @Test void ledgerWaitSleepsUntilReadyAndForgetsUnloadedChunks() {
        var visits = new SurfaceWeatherThawService.Visits();
        visits.request(WEST, false); // already loaded on JOIN
        visits.request(EAST, true);  // new load
        var turns = new ArrayList<Long>();
        var generated = new ArrayList<Long>();
        for (int tick = 0; tick < 40; tick++) {
            visits.retryLedger(() -> false);
            visits.tick(List.of(), (x, z, first) -> {
                long key = ChunkPos.pack(x, z);
                turns.add(key);
                if (first) generated.add(key);
                visits.awaitLedger(key);
                return false;
            });
        }
        assertEquals(List.of(WEST, EAST), turns);
        assertEquals(List.of(EAST), generated);
        visits.forget(EAST);
        for (int i = 0; i < 3; i++) {
            visits.retryLedger(() -> true);
            visits.tick(List.of(), (x, z, first) -> {
                assertFalse(first);
                turns.add(ChunkPos.pack(x, z));
                return false;
            });
        }
        assertEquals(List.of(WEST, EAST, WEST), turns);
    }

    @Test void ledgerWaitPreservesOrdinaryTurnsAndBoundsTheWakeup() {
        var visits = new SurfaceWeatherThawService.Visits();
        var waiting = new ArrayList<Long>();
        for (int x = 0; x < 7; x++) {
            long key = ChunkPos.pack(x, 0);
            waiting.add(key);
            visits.awaitLedger(key);
        }
        visits.retryLedger(() -> false);
        visits.tick(List.of(waiting.get(2)), (x, z, generated) -> {
            assertEquals(2, x);
            assertTrue(generated);
            return false;
        });
        visits.request(waiting.get(4), true);
        var resumed = new ArrayList<Integer>();
        for (int tick = 0; tick < 5; tick++) {
            visits.retryLedger(() -> true);
            int before = resumed.size();
            visits.tick(List.of(), (x, z, generated) -> {
                assertEquals(x == 4, generated);
                resumed.add(x);
                return false;
            });
            assertTrue(resumed.size() - before <= 2);
        }
        assertEquals(List.of(4, 0, 1, 3, 5, 6), resumed);
    }
}
