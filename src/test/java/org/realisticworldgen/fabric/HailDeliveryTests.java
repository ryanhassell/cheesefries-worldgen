package org.realisticworldgen.fabric;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.WeatherEventState;
import org.realisticworldgen.planet.atmosphere.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.WeatherEventState.Kind.HAIL;

class HailDeliveryTests {
    private static WeatherFrame frame(int step, double rate, double mm, float background, boolean neighbour) {
        return frame(step, rate, mm, background, neighbour, false);
    }

    private static WeatherFrame frame(int step, double rate, double mm, float background, boolean neighbour, boolean eye) {
        var grid = new AtmosGrid(1, 8, 512, 1, 4096, Topology.BOUNDED);
        var state = new AtmosState(step, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        Arrays.fill(state.ts, 22);
        Arrays.fill(d.tDay, 22);
        Arrays.fill(d.hMeanY, 64);
        Arrays.fill(d.rainFrac, 1);
        Arrays.fill(d.precip, background);
        if (eye) {
            var cyclone = new TropicalCyclone();
            cyclone.id = 9;
            cyclone.stage = TropicalCyclone.Stage.HURRICANE;
            cyclone.vmax = 65;
            cyclone.rmw = 900;
            state.cyclones.add(cyclone);
        }
        for (int i = 1; i <= (neighbour ? 2 : 1); i++) {
            var c = new ConvectiveCell();
            c.id = i;
            c.kind = ConvectiveCell.Kind.SUPERCELL;
            c.stage = ConvectiveCell.Stage.MATURE;
            c.r = 1000;
            c.baseY = 180;
            c.topY = c.elY = 700;
            c.hailMm = i == 1 ? mm : 0;
            state.cells.add(c);
            d.setCoreRate(i, i == 1 ? rate : .010);
        }
        return FrameQuantizer.build(state, d, grid, 847, .25f, .5f, 1);
    }

    private static AtmosphereWeatherAdapter.Natural sample(WeatherFrame a, WeatherFrame b) {
        var s = WeatherSampler.sample(a, b, 0, 65, 0, 64, (a.tick() + b.tick()) / 2.0, null);
        return AtmosphereWeatherAdapter.natural(s, 1);
    }

    private static WeatherEventState classify(AtmosphereWeatherAdapter.Natural n) {
        return AtmosphereWeatherAdapter.classify(n, 0, null, 0).event();
    }

    @Test void isolatedShaftTriggersHailWithoutInflatingRain() {
        for (double rate : new double[]{.0003, .002}) {
            var f = frame(1, rate, 25, 0, false);
            var n = sample(f, f);
            var event = classify(n);
            assertTrue(n.rain() > 0 && n.rain() < .12);
            assertEquals(HAIL, event.kind());
            assertEquals(.1 + 25.0 / 60, event.intensity(), 1e-6);
            assertTrue(WeatherExposurePolicy.hailInterval(event, 1, false) > 0);
            assertEquals(0, WeatherExposurePolicy.hailInterval(event, 1, true));
            assertEquals(0, WeatherExposurePolicy.hailInterval(event, 0, false));
        }
    }

    @Test void drySourceCannotBorrowRainFromGridNeighbourOrLaterFrame() {
        var dry = frame(1, 0, 60, 0, false);
        var grid = frame(1, 0, 60, .010f, false);
        var other = frame(1, 0, 60, 0, true);
        var later = frame(2, .020, 0, 0, false);
        for (var n : new AtmosphereWeatherAdapter.Natural[]{sample(dry, dry), sample(grid, grid),
                sample(other, other), sample(dry, later)}) {
            assertEquals(0, n.hailMm());
            assertNotEquals(HAIL, classify(n).kind());
        }
        assertEquals(0, sample(dry, dry).rain());
        assertTrue(sample(grid, grid).rain() > .25);
        assertTrue(sample(other, other).rain() > .25);
        assertTrue(sample(dry, later).rain() > .25);
    }

    @Test void hailHoldCannotCarryDamageIntoDryAirOrSnow() {
        var held = new AtmosphereWeatherAdapter.Memory(HAIL, 0, 0);
        for (double rain : new double[]{0, .02}) {
            var n = new AtmosphereWeatherAdapter.Natural(rain, rain * 2, 0, 0, 0, 25, 0);
            var event = AtmosphereWeatherAdapter.classify(n, 0, held, 5).event();
            assertNotEquals(HAIL, event.kind());
            assertEquals(0, WeatherExposurePolicy.hailInterval(event, 1, false));
        }
        for (double mm : new double[]{2, 4, 5, 9.5, 10}) {
            var f = frame(1, .002, mm, 0, false);
            var n = sample(f, f);
            assertEquals(mm >= 5, classify(n).kind() == HAIL);
            assertEquals(mm >= 4, AtmosphereWeatherAdapter.classify(n, 0, held, 250).event().kind() == HAIL);
            assertEquals(mm >= 10, WeatherExposurePolicy.hailInterval(classify(n), 1, false) > 0);
        }
    }

    @Test void clearedCycloneEyeShieldsTheSameShaftAsRain() {
        var f = frame(1, .002, 25, 0, false, true);
        var n = sample(f, f);
        assertEquals(0, n.hailMm());
        assertNotEquals(HAIL, classify(n).kind());
    }
}
