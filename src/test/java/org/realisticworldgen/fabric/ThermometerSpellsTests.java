package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.atmosphere.AtmosDiagnostics;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;

import static org.junit.jupiter.api.Assertions.*;

class ThermometerSpellsTests {
    private static final long END = ThermometerSpells.DURATION;

    private static ThermometerSpells beforeThreshold(double departure) {
        var log = new ThermometerSpells();
        for (long t = 0; t < END; t += ThermometerBlock.UPDATE_TICKS)
            assertNull(log.observe(9, 1, t, t + 50, departure, 35));
        return log;
    }

    @Test void ordinaryHeatAndColdNeverQualifyAndRepeatedClicksDoNotAccrueTime() {
        var log = new ThermometerSpells();
        for (int t = 0; t <= END * 2; t++) {
            assertNull(log.observe(0, 1, t, t, 6.99, 48));
            assertNull(log.observe(1, 1, t, t, -6.99, -35));
            assertNull(log.observe(2, 1, 25, 25, 12, 40));
        }
    }

    @Test void oneReadingKeepsLocalTemperatureAndExplainsTheDeparture() {
        var log = beforeThreshold(7);
        assertNull(log.observe(9, 1, END - 1, END + 49, 7, 33));
        var hot = log.observe(9, 1, END, END + 50, 7.6, 33.25);
        assertNotNull(hot);
        assertEquals(ThermometerSpells.Label.HEATWAVE, hot.label());
        var air = ThermometerReading.of(ThermometerReading.Source.PLANET, 33.25);
        assertEquals("33.3 °C · Heatwave (8 °C above normal)", hot.message(air).getString());
        assertEquals(ThermometerSpells.Label.WARM, log.observe(9, 1, END, END + 50, 7.6, 15).label());
        assertNull(log.observe(9, 1, END + 1, END + 51, 6.99, 33));
        var cold = beforeThreshold(-7).observe(9, 1, END, END + 50, -7, -4);
        assertNotNull(cold);
        assertEquals(ThermometerSpells.Label.COLD, cold.label());
        var frost = ThermometerReading.of(ThermometerReading.Source.PLANET, -4);
        assertEquals("-4.0 °C · Cold snap (7 °C below normal)", cold.message(frost).getString());
    }

    @Test void missingDataReversalSleepAndReloadNeverFillAnObservationGap() {
        for (double interrupted : new double[]{Double.NaN, Double.POSITIVE_INFINITY, 0, 5, -9}) {
            var log = beforeThreshold(9);
            assertNull(log.observe(9, 1, END, END + 50, interrupted, 33));
            assertNull(log.observe(9, 1, END + 100, END + 150, 9, 33));
        }
        assertNull(beforeThreshold(9).observe(9, 1, END + 100, END + 150, 9, 33));
        assertNull(beforeThreshold(9).observe(9, 1, END + 9000, END + 50, 9, 33));
        assertNull(beforeThreshold(9).observe(9, 1, 0, END + 50, 9, 33));
        assertNull(beforeThreshold(9).observe(9, 2, END, END + 50, 9, 33));
        assertNull(beforeThreshold(9).observe(8, 1, END, END + 50, 9, 33));
        assertNull(new ThermometerSpells().observe(9, 1, END, END + 50, 9, 33));
    }

    @Test void historyEvictionIsBoundedAndConservative() {
        var log = beforeThreshold(9);
        for (int i = 0; i < ThermometerSpells.MAX_CELLS; i++)
            assertNull(log.observe(i + 10, 1, END, END + 50, 9, 33));
        assertNull(log.observe(9, 1, END, END + 50, 9, 33));
    }

    private static WeatherFrame frame(int k, long source) {
        var grid = new AtmosGrid(1, 1, 512, 8, 512, PlanetConfig.Topology.BOUNDED);
        return FrameQuantizer.build(new AtmosState(k, 100, 1), new AtmosDiagnostics(1), grid, source, 0, 0, 0);
    }

    private static AtmosphereService.AtmosphereSnapshot snapshot(AtmosphereService.Health health, WeatherFrame ahead) {
        return new AtmosphereService.AtmosphereSnapshot(health, "", frame(0, 1), frame(1, 1), ahead,
                2, 50, 0, Long.MIN_VALUE, 2, 0, 0, 0, 0, 0, 0, 0, null, null, null);
    }

    @Test void aHeldOrForeignFrameCannotExtendAnObservation() {
        assertFalse(ThermometerSpells.live(null, 50));
        for (var health : AtmosphereService.Health.values()) {
            var snapshot = snapshot(health, frame(2, 1));
            boolean running = health == AtmosphereService.Health.RUNNING;
            assertEquals(running, ThermometerSpells.live(snapshot, 50));
            assertEquals(running, ThermometerSpells.live(snapshot, 150));
            assertFalse(ThermometerSpells.live(snapshot, 201));
            assertFalse(ThermometerSpells.live(snapshot, -1));
        }
        assertFalse(ThermometerSpells.live(snapshot(AtmosphereService.Health.RUNNING, frame(2, 2)), 150));
        assertFalse(ThermometerSpells.live(snapshot(AtmosphereService.Health.RUNNING, null), 150));
    }
}
