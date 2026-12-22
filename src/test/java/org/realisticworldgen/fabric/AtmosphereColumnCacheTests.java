package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereService.AtmosphereSnapshot;
import org.realisticworldgen.fabric.AtmosphereService.Health;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.atmosphere.*;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereWeatherAdapter.*;

class AtmosphereColumnCacheTests {
    private static final WeatherClock.Source SOURCE = new WeatherClock.Source(847, 1, 1, 1);

    private static WeatherFrame frame(int step, long source, boolean wet) {
        var grid = new AtmosGrid(1, 8, 512, 1, 4096, Topology.BOUNDED);
        var state = new AtmosState(step, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        Arrays.fill(d.precip, wet ? .04f : 0f);
        Arrays.fill(d.rainFrac, 1);
        Arrays.fill(d.hMeanY, 63);
        Arrays.fill(d.tDay, 15);
        Arrays.fill(state.ts, 15);
        Arrays.fill(state.ta, 8);
        return FrameQuantizer.build(state, d, grid, source, 0, 0, 0);
    }

    private static AtmosphereSnapshot snapshot(Health health, WeatherFrame a, WeatherFrame b) {
        return new AtmosphereSnapshot(health, "fixture", a, b, null, 2, 100, 100, Long.MIN_VALUE,
                2, 0, 0, 0, 0, 0, 0, 0, null, null, null);
    }

    private static WeatherClockService.Advance clock(long tick, WeatherClock.Source source) {
        return new WeatherClockService.Advance(tick, tick, tick, 0, 1, source, WeatherClock.Observation.NORMAL, List.of());
    }

    private static Column read(ColumnCache cache, AtmosphereSnapshot s, long game, long tick) {
        return cache.sample(7, s, clock(tick, SOURCE), game, 8, 8, 63, null);
    }

    @Test void firstLiveFrameReplacesDryAndLosingFramesImmediatelyStopsRain() {
        var cache = new ColumnCache();
        var wet = snapshot(Health.RUNNING, frame(1, 847, true), frame(2, 847, true));
        assertEquals(0, read(cache, null, 40, 100).visibility());
        assertTrue(read(cache, wet, 40, 100).rain() > PHASE_MIN);
        assertEquals(0, read(cache, null, 40, 100).visibility());
        assertEquals(0, read(cache, snapshot(Health.RUNNING, null, null), 41, 101).visibility());
    }

    @Test void replacementSourceAtIdenticalTicksCannotInheritRain() {
        var cache = new ColumnCache();
        var wet = snapshot(Health.RUNNING, frame(1, 847, true), frame(2, 847, true));
        var dry = snapshot(Health.RUNNING, frame(1, 848, false), frame(2, 848, false));
        assertTrue(read(cache, wet, 40, 100).rain() > PHASE_MIN);
        assertEquals(0, read(cache, dry, 40, 100).visibility());
        assertTrue(read(cache, wet, 40, 100).rain() > PHASE_MIN);
    }

    @Test void sleepInvalidatesWetAndDryEvenWhenNoColumnWasReadOnTheJumpTick() {
        for (boolean wet : new boolean[]{false, true}) {
            var cache = new ColumnCache();
            var s = snapshot(Health.RUNNING, frame(1, 847, wet), frame(2, 847, !wet));
            assertEquals(wet, read(cache, s, 40, 100).rain() > PHASE_MIN);
            // No read on the sleep tick. A normal observation now holds the opposite end of the pair.
            var after = read(cache, s, 42, 12102);
            assertEquals(!wet, after.rain() > PHASE_MIN);
            assertSame(after, read(cache, s, 43, 12103));
        }
    }

    @Test void failedPublicationFadesEvenIfTheFrameObjectsAreUnchanged() {
        var cache = new ColumnCache();
        var a = frame(1, 847, true);
        var b = frame(2, 847, true);
        assertTrue(read(cache, snapshot(Health.RUNNING, a, b), 40, 100).rain() > PHASE_MIN);
        assertEquals(0, read(cache, snapshot(Health.FAILED, a, b), 40, 100).visibility());
    }

    @Test void sameTickJumpRefreshesEveryPreviouslyReadColumn() {
        var cache = new ColumnCache();
        var s = snapshot(Health.RUNNING, frame(1, 847, true), frame(2, 847, false));
        for (int i = 0; i < 2; i++) {
            assertTrue(cache.sample(i, s, clock(100, SOURCE), 40, 8 + 16 * i, 8, 63, null).rain() > PHASE_MIN);
        }
        for (int i = 0; i < 2; i++) {
            assertEquals(0, cache.sample(i, s, clock(12100, SOURCE), 40, 8 + 16 * i, 8, 63, null).visibility());
        }
    }

    @Test void stableWeatherKeepsTheExistingAccessOrderedBound() {
        var cache = new ColumnCache();
        var s = snapshot(Health.RUNNING, frame(1, 847, true), frame(2, 847, true));
        var clock = clock(100, SOURCE);
        var first = cache.sample(0, s, clock, 40, 8, 8, 63, null);
        for (int i = 1; i < CACHE_MAX; i++) {
            cache.sample(i, s, clock, 40, 8 + (i % 64) * 16, 8 + (i / 64) * 16, 63, null);
        }
        assertSame(first, cache.sample(0, s, clock, 40, 8, 8, 63, null));
        cache.sample(CACHE_MAX, s, clock, 40, 8, 1032, 63, null);
        assertEquals(CACHE_MAX, cache.size());
        assertTrue(cache.containsKey(0L));
        assertFalse(cache.containsKey(1L));
    }

    @Test void ordinaryTicksReuseColumnsButNotAcrossClockSourceOrBucketChanges() {
        var cache = new ColumnCache();
        var s = snapshot(Health.RUNNING, frame(1, 847, true), frame(2, 847, true));
        var first = read(cache, s, 40, 100);
        for (int i = 1; i < 10; i++) assertSame(first, read(cache, s, 40 + i, 100 + i));
        var next = read(cache, s, 50, 110);
        assertNotSame(first, next);
        assertNotSame(next, cache.sample(7, s, clock(110, new WeatherClock.Source(848, 1, 1, 1)),
                50, 8, 8, 63, null));
        assertEquals(1, cache.size());
    }
}
