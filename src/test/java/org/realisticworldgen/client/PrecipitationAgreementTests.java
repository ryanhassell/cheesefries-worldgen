package org.realisticworldgen.client;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereWeatherAdapter;
import org.realisticworldgen.planet.atmosphere.AtmosphereNow;
import org.realisticworldgen.planet.atmosphere.WeatherSample;

import static net.minecraft.world.level.biome.Biome.Precipitation.*;
import static org.junit.jupiter.api.Assertions.*;

class PrecipitationAgreementTests {
    // Same input at both readers. A moving camera need not see the chunk centre's exact sample.
    private static AtmosphereNow at(float rain, float snow) {
        var point = new AtmosphereNow.Player(rain, snow, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        return new AtmosphereNow(true, 1, 1, 50, 50, 0, 1, 1, false, null, null, 0, 0,
                point, point, List.of(), List.of());
    }

    @Test void dryTraceCannotTriggerColumnsOrSound() {
        for (var now : List.of(at(.04f, 0), at(0, .03f), at(.04f, .04f))) {
            assertEquals(NONE, AtmosphereFacade.precipitation(now));
            assertEquals(0F, AtmosphereFacade.skyRain(now));
            assertTrue(AtmosphereFacade.suppressesVanilla(now));
        }
    }

    @Test void warmerSideOfMixedShowerStaysRain() {
        assertEquals(RAIN, AtmosphereFacade.precipitation(at(.201f, .2f)));
        assertEquals(RAIN, AtmosphereFacade.precipitation(at(.2f, .2f)));
        assertEquals(SNOW, AtmosphereFacade.precipitation(at(.2f, .201f)));
    }

    @Test void sameSampleAgreesWithBlockPhaseAcrossTransitions() {
        var s = new WeatherSample();
        int mismatches = 0;
        for (int r = 0; r <= 100; r++) for (int w = 0; w <= 100; w++) {
            s.rainIntensity = r / 100F;
            s.snowIntensity = w / 100F;
            var phase = AtmosphereWeatherAdapter.phase(AtmosphereWeatherAdapter.columnOf(s, 1));
            var now = at(s.rainIntensity, s.snowIntensity);
            if (phase != AtmosphereFacade.precipitation(now)
                    || (phase == NONE) != AtmosphereFacade.suppressesVanilla(now)
                    || (phase != NONE) != AtmosphereSkyMapping.raining(AtmosphereFacade.skyRain(now))) mismatches++;
        }
        assertEquals(0, mismatches, "phase or presence mismatches out of 10201");
    }

    @Test void continuousFromDryToFullAtTheServerThreshold() {
        float knee = (float)AtmosphereWeatherAdapter.PHASE_MIN;
        assertEquals(0, AtmosphereFacade.rain(at(Math.nextDown(knee), 0)));
        assertTrue(AtmosphereFacade.rain(at(Math.nextUp(knee), 0)) < .000001f);
        float last = 0;
        for (int i = 0; i <= 1000; i++) {
            var now = at(i / 1000F, i / 1000F);
            float rain = AtmosphereFacade.rain(now);
            assertEquals(rain, AtmosphereFacade.snow(now));
            assertTrue(rain >= last && rain - last < .0011F);
            last = rain;
        }
        assertEquals(1F, last);
    }
}
