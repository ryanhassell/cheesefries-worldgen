package org.realisticworldgen.fabric.season;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.season.SeasonCalendar;
import org.realisticworldgen.planet.season.SeasonSetPlan;

import static org.junit.jupiter.api.Assertions.*;

class SeasonMigrationBoundaryTests {
    @Test void repeatedSkipWaitsThroughRestorationEvenBelowThePublicCatchUpThreshold() {
        for (int rate : new int[]{0, 100, 250, 4000}) {
            var original = SeasonCalendar.identity().withRate(0, rate);
            var first = new Seasons.Snapshot(12000, 0, original);
            assertFalse(SeasonCommands.movePending(first));
            var move = assertInstanceOf(SeasonSetPlan.Move.class,
                    SeasonSetPlan.planSkip(SeasonCommands.stateFor(first, false, 0), 1, true));
            var schedule = original;
            for (var change : move.rateChanges()) {
                schedule = schedule.withRate(change.atWeatherTick(), change.rateMilli());
            }
            assertTrue(SeasonCommands.movePending(new Seasons.Snapshot(12000, 0, schedule)));
            var reloaded = SeasonCalendar.fromLongs(schedule.toLongs()).forPlay(13280);
            var partial = new Seasons.Snapshot(13280, 22720, reloaded);
            assertFalse(partial.catchingUp());
            assertTrue(SeasonCommands.movePending(partial));
            var done = new Seasons.Snapshot(36000, 0, reloaded);
            assertFalse(SeasonCommands.movePending(done));
            assertEquals(rate, done.rateMilli());
            assertEquals(first.seasonTick() + 24000, done.seasonTick());
        }
    }

    @Test void aSavedFutureLockSendsAtItsBoundaryEvenWithoutAJumpOrDrain() {
        var saved = SeasonCalendar.startingAt(-5000).withRate(0, 250).withRate(1280, 0);
        var calendar = SeasonCalendar.fromLongs(saved.toLongs()).forPlay(1200);
        var before = new Seasons.Snapshot(1260, 0, calendar);
        var locked = new Seasons.Snapshot(1280, 0, calendar);
        assertTrue(SeasonCommands.movePending(before));
        assertFalse(SeasonCommands.movePending(locked));
        var previous = new SeasonClockPackets.Sent(before, true);
        var now = new SeasonClockPackets.Sent(locked, true);
        assertTrue(SeasonClockPackets.shouldSend(WeatherClock.Observation.NORMAL, !now.equals(previous), false, 1280));
        assertEquals(0, SeasonClockPackets.payload(locked, true).rateMilli());
        assertEquals(now, new SeasonClockPackets.Sent(new Seasons.Snapshot(1300, 0, calendar), true));
    }
}
