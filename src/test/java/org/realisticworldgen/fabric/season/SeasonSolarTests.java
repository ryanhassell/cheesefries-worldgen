package org.realisticworldgen.fabric.season;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.season.ClimatologySeasonForcing;
import org.realisticworldgen.planet.season.FrameSeasonForcing;
import org.realisticworldgen.planet.season.SeasonCalendar;
import org.realisticworldgen.planet.season.SeasonField;
import org.realisticworldgen.planet.season.SeasonLaws;
import org.realisticworldgen.planet.season.SeasonStepper;

import static org.junit.jupiter.api.Assertions.*;

class SeasonSolarTests {
    private static final long START = 528000;
    private static final SeasonCalendar PLAY = SeasonCalendar.identity().forPlay(START);

    private record Meadow(double latitude) implements SeasonField.Climate {
        public int cells() { return 1; }
        public double seasonLatitude(int i) { return latitude; }
        public double annualRainMm(int i) { return 320; }
        public double dailyMeanC(int i, long tick) { return 0; }
    }

    @Test void afterRewindTheFieldFollowsDaylightButSamplesWeatherAtTheUnshiftedTick() {
        var policy = WeatherClock.Policy.climatology(1280);
        var source = new WeatherClock.Source(1, 2, 847, 0);
        for (int time : new int[]{6000, 10800, 18000, 22800}) {
            long from = START + time;
            var start = WeatherClock.initial(policy, source, from, 100);
            var rewind = WeatherClock.advance(policy, source, start, from - 12000, 101);
            assertEquals(WeatherClock.Observation.REANCHORED, rewind.observation());
            var state = WeatherClock.advance(policy, source, rewind.state(), from - 10800, 1301).state();
            long to = state.processedWeatherTick();
            assertEquals(from + 1200, to);
            var clock = new Seasons.Snapshot(to, state.pendingTicks(), PLAY, WeatherClock.sunOffsetTicks(state));
            var meadow = new Meadow(time < 12000 ? -.56 : .56);
            var base = SeasonService.climatology(meadow, clock);
            var live = new FrameSeasonForcing(base, 1, new FrameSeasonForcing.FrameSource() {
                public boolean available() { return true; }
                public FrameSeasonForcing.Sample sample(int cell, long tick) {
                    assertEquals(to, tick);
                    return new FrameSeasonForcing.Sample(0, 0, .15, 1);
                }
            });
            var slice = live.slice(from, to);
            assertEquals(120, slice.seasonTo() - slice.seasonFrom());
            assertEquals(PLAY.seasonTick(to), slice.seasonTo());
            assertEquals(0, slice.precipitationMm(0));
            var field = new SeasonField(meadow);
            field.step(slice);
            byte[] packet = new byte[SeasonFieldPackets.CELL_BYTES];
            SeasonFieldPackets.putCell(packet, 0, field, 0, 90);
            boolean night = time < 12000;
            assertEquals(night, SeasonFieldPackets.decodeCell(packet, 0, clock.seasonTick()).frost());
            assertEquals(night, SeasonFieldPackets.iceOf(packet, 0) > 0);
            assertEquals(night, slice.temperature(0) < 0);
            assertEquals(night, slice.meanSun(0) < SeasonLaws.HOAR_NIGHT_SUN);
        }
    }

    @Test void coldHourAndRateChangesStayOnTheWeatherCalendar() {
        long cold = START + 9000;
        var calendar = PLAY.withRate(cold + 1, 4000);
        var clock = new Seasons.Snapshot(START + 24000, 0, calendar, 12000);
        var slice = SeasonService.climatology(new Meadow(.56), clock).slice(START, START + 24000);
        assertEquals(.375, slice.coldPosition());
        assertEquals(calendar.seasonTick(cold), slice.seasonAtCold());
        assertEquals(calendar.seasonTick(START), slice.seasonFrom());
        assertEquals(clock.seasonTick(), slice.seasonTo());
        assertEquals(1 / Math.PI, slice.meanSun(0), 1e-12);
    }

    @Test void unshiftedSleepAndSlowYearUseExactlyThePreviousSlices() {
        var meadow = new Meadow(.56);
        var clock = new Seasons.Snapshot(START + 24000, 0, PLAY);
        var expected = new ClimatologySeasonForcing(meadow, PLAY::seasonTick);
        var actual = SeasonService.climatology(meadow, clock);
        for (var step : SeasonStepper.plan(START + 13200, START + 24000).steps()) {
            var a = expected.slice(step.from(), step.to());
            var b = actual.slice(step.from(), step.to());
            assertEquals(a.meanSun(0), b.meanSun(0));
            assertEquals(a.temperature(0), b.temperature(0));
            assertEquals(a.precipitationMm(0), b.precipitationMm(0));
            assertEquals(a.seasonTo(), b.seasonTo());
        }
    }
}
