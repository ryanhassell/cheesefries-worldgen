package org.realisticworldgen.fabric.season;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereService.AtmosphereSnapshot;
import org.realisticworldgen.fabric.AtmosphereService.Health;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.atmosphere.*;
import org.realisticworldgen.planet.season.*;

import static org.junit.jupiter.api.Assertions.*;

class SeasonFrameHistoryTests {
    private static final class Meadow implements SeasonField.Climate {
        public int cells() { return 1; }
        public double seasonLatitude(int i) { return .56; }
        public double annualRainMm(int i) { return 320; }
        public double dailyMeanC(int i, long tick) {
            int day = (int) (tick / 24000);
            return day == 18 ? 5.5 : day == 12 ? 22 : -2;
        }
    }

    private static WeatherFrame storm(AtmosStatics statics, int step) {
        var grid = statics.grid();
        var state = new AtmosState(step, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        int sun = step * 100 % 24000;
        for (int i = 0; i < grid.count(); i++) {
            d.tDay[i] = 5.5f;
            d.cloudLow[i] = .8f;
            d.precip[i] = .012f;
            state.ts[i] = (float) AtmosClimatology.tclimS(5.5, statics.landFrac(i), .8, sun) - 3;
            state.ta[i] = -14;
            d.rainFrac[i] = (float) AtmosColumn.liquidFraction(state.ta[i], state.ts[i]);
        }
        return FrameQuantizer.build(state, d, grid, 847, 0, sun / 24000f, 0);
    }

    @Test void dawnStormCannotKillFlowersDuringThePreviousNight() {
        var config = new PlanetConfig(4096, 32, 8, .7, 1, .45, 63, PlanetConfig.Topology.BOUNDED, true);
        var grid = AtmosGrid.of(config);
        var statics = AtmosStatics.of(new PlanetModel(847, config), grid, AtmosTopology.of(grid, config));
        var snapshot = new AtmosphereSnapshot(Health.RUNNING, "", storm(statics, 240), storm(statics, 241),
                storm(statics, 242), 242, 24009, 24000, Long.MIN_VALUE, 1, 0, 0, 0, 0, 0, 0, 0, null, null, null);
        var source = SeasonService.frameSource(snapshot, statics, new int[]{148}, 1500);
        var meadow = new Meadow();
        var base = new ClimatologySeasonForcing(meadow, SeasonCalendar.startingAt(18 * 24000L)::seasonTick);
        var forcing = new FrameSeasonForcing(base, 1, source);
        var field = new SeasonField(meadow);
        field.setState(0, 6, 9, .4 * field.gRefCell(0), 0, 0, 0, 10, 0, 0, 10, 0);
        double mm = 0;
        for (var step : SeasonStepper.plan(13200, 24000).steps()) {
            var slice = forcing.slice(step.from(), step.to());
            field.step(slice);
            mm += slice.precipitationMm(0);
        }
        assertFalse(field.frostKilled(0));
        assertEquals(8 * .5 + 1200 * source.sample(0, 24000).precipMmPerTick(), mm, 1e-5);
        assertNull(source.sample(0, 23999));
        for (long tick : new long[]{24000, 24050, 24150, 24200, 24300}) {
            var live = SeasonFrameSampler.sample(snapshot, statics, 148, tick, 1500);
            assertEquals(live.anomalyC(), source.sample(0, tick).anomalyC());
            assertEquals(live.precipMmPerTick(), source.sample(0, tick).precipMmPerTick());
        }
    }
}
