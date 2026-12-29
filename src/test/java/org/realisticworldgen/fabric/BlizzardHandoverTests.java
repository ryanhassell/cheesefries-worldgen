package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.WeatherEventState.Kind;

import static org.junit.jupiter.api.Assertions.*;

class BlizzardHandoverTests {
    private static AtmosphereWeatherAdapter.Natural snow(double intensity, double wind) {
        return new AtmosphereWeatherAdapter.Natural(0, intensity, 0, wind, 0, 0, 0);
    }

    @Test void leavingTheWindForCalmSnowCannotFreezeOnePlayerButNotTheirNeighbour() {
        var entered = AtmosphereWeatherAdapter.classify(snow(.6, 22), 0, null, 100);
        assertEquals(Kind.BLIZZARD, entered.event().kind());
        assertTrue(WeatherExposurePolicy.blizzard(entered.event(), 1));
        var history = entered.next();
        var calm = snow(.6, 0);
        var neighbour = AtmosphereWeatherAdapter.classify(calm, 0, null, 105).event();
        assertEquals(Kind.SNOW, neighbour.kind());
        for (int tick = 105; tick <= 305; tick += 5) {
            var arrived = AtmosphereWeatherAdapter.classify(calm, 0, history, tick);
            assertEquals(neighbour, arrived.event());
            assertEquals(0, WeatherExposurePolicy.frozenTicks(0, 140, arrived.event(), 1, 5, true, false));
            history = arrived.next();
        }
    }

    @Test void keepWindHysteresisAndSnowDwellOnlyWhileWindSupportsTheBlizzard() {
        var held = new AtmosphereWeatherAdapter.Memory(Kind.BLIZZARD, 0, 0);
        double exit = 15.6 * AtmosphereWeatherAdapter.LEAVE;
        assertEquals(Kind.BLIZZARD, AtmosphereWeatherAdapter.classify(snow(.6, exit), 0, held, 5).event().kind());
        var left = AtmosphereWeatherAdapter.classify(snow(.6, Math.nextDown(exit)), 0, held, 5);
        assertEquals(Kind.SNOW, left.event().kind());
        assertEquals(Kind.SNOW, AtmosphereWeatherAdapter.classify(snow(.6, 14), 0, left.next(), 10).event().kind());
        assertEquals(Kind.BLIZZARD, AtmosphereWeatherAdapter.classify(snow(.6, 15.6), 0, left.next(), 10).event().kind());

        var lull = snow(.25, 20);
        long dwell = AtmosphereWeatherAdapter.MIN_DWELL_TICKS;
        assertEquals(Kind.BLIZZARD, AtmosphereWeatherAdapter.classify(lull, 0, held, dwell - 1).event().kind());
        assertEquals(Kind.SNOW, AtmosphereWeatherAdapter.classify(lull, 0, held, dwell).event().kind());
    }
}
