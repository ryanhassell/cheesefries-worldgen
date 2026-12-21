package org.realisticworldgen.fabric.season;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.WeatherClockService;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.season.SeasonCalendar;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SeasonClockDrainTests {
    @Test void sleepSendsOnceMoreAtTheFinalProcessedTick() {
        assertEquals(List.of(1, 9), sends(11_000));
        assertEquals(List.of(1, 5), sends(6_000));
    }

    @Test void aLongSkipStillReportsThePublicThresholdAndTheFinalDrain() {
        assertEquals(List.of(1, 38, 57), sends(72_000));
    }

    @Test void walkingAndSingleTickSkipsDoNotAddPackets() {
        assertEquals(List.of(), sends(1));
        assertEquals(List.of(1), sends(1_280));
        assertEquals(List.of(1, 2), sends(1_281));
    }

    private static List<Integer> sends(int jump) {
        var policy = WeatherClockService.POLICY;
        var source = new WeatherClock.Source(1, 2, 3, 4);
        var state = WeatherClock.initial(policy, source, 13_000, 1_200);
        var calendar = SeasonCalendar.identity();
        var previous = new SeasonClockPackets.Sent(new Seasons.Snapshot(13_000, 0, calendar), true);
        var sent = new ArrayList<Integer>();
        for (int i = 1; i <= 80; i++) {
            var step = WeatherClock.advance(policy, source, state, 13_000L + jump + i - 1, 1_200L + i);
            state = step.state();
            long tick = state.processedWeatherTick();
            var snapshot = new Seasons.Snapshot(tick - tick % 20, state.pendingTicks(), calendar);
            var now = new SeasonClockPackets.Sent(snapshot, true);
            if (SeasonClockPackets.shouldSend(step.observation(), !now.equals(previous), snapshot.catchingUp(), 1_200L + i)) {
                sent.add(i);
            }
            previous = now;
        }
        assertEquals(0L, state.pendingTicks());
        return sent;
    }
}
