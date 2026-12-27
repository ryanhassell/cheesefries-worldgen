package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereService.Health;
import org.realisticworldgen.planet.WeatherEventState;
import org.realisticworldgen.planet.atmosphere.WeatherSample;

import static org.junit.jupiter.api.Assertions.*;

class PausedHailTests {
    private static WeatherSample shower() {
        var s = new WeatherSample();
        s.rainIntensity = .125f;
        s.hailMm = 12;
        s.windX = 7;
        s.lightningPotential = .25f;
        return s;
    }

    @Test void pausedHailFallsBelowTheHitThresholdBeforeTheShowerDisappears() {
        var s = shower();
        var active = WeatherEventState.Kind.HAIL;
        var history = new AtmosphereWeatherAdapter.Memory(active, 0, 0);
        for (int age = 0; age <= 1200; age += 5) {
            double fade = AtmosphereWeatherAdapter.staleFade(age);
            var site = AtmosphereWeatherAdapter.natural(s, fade, Health.PAUSED);
            var result = AtmosphereWeatherAdapter.classify(site, 0, history, age);
            history = result.next();
            assertEquals(12 * fade, site.hailMm(), 1e-6, "stale age " + age);
            assertEquals(age <= 200, WeatherExposurePolicy.wouldHit(result.event(), 1));
            assertFalse(WeatherExposurePolicy.wouldHit(result.event(), 0));
            assertEquals(0, WeatherExposurePolicy.hailInterval(result.event(), 1, true));
            if (age == 600) assertEquals(active, result.event().kind()); // still small hail
            if (age >= 1050) assertNotEquals(active, result.event().kind());
            assertEquals(.125 * fade, site.rain(), 1e-6);
            assertEquals(7, site.windX());
            assertEquals(.25, site.convective());
        }
    }

    @Test void freshHailAndTheTerminalFadeAreUnchanged() {
        var s = shower();
        assertEquals(12, AtmosphereWeatherAdapter.natural(s, 1, Health.RUNNING).hailMm());
        for (var health : new Health[]{Health.FAILED, Health.PAUSED_UNTIL_RESTART}) {
            var n = AtmosphereWeatherAdapter.natural(s, .5, health);
            assertEquals(6, n.hailMm());
            assertEquals(3.5, n.windX());
            assertEquals(.125, n.convective());
        }
    }
}
