package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.atmosphere.AtmosphereTimeline;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;
import org.realisticworldgen.planet.atmosphere.WindowCodec;

import static org.junit.jupiter.api.Assertions.*;

class HealthVisibilityTests {
    private static WeatherSample fog() {
        var s = new WeatherSample();
        s.fogDensity = s.inCloud = 1;
        s.fogTopY = 113;
        s.visibilityBlocks = (float) (1 / (1 / WeatherSampler.CLEAR_VISIBILITY + .15));
        return s;
    }

    @Test void silentOrFailedWeatherCannotKeepTheRendererInAnExpiredFogBank() {
        for (int status : new int[]{0, AtmosphereHealthFade.FAILED_CODE, AtmosphereHealthFade.PAUSED_UNTIL_RESTART_CODE}) {
            var health = new AtmosphereHealthFade();
            var point = new WindowCodec.Point(847, status, 0, new WindowCodec.Clock(0, 0, 1),
                    false, 1, .5f, 0, 1, false, 0, 0, 0, 0, 0);
            health.acceptPoint(new AtmosphereTimeline(), 0, WindowCodec.decodePoint(WindowCodec.encodePoint(point)));
            long game = status == 0 ? 2400 : 1200;
            health.observe(game);
            var s = fog();
            assertEquals(0, health.factor(game));
            AtmosphereHealthFade.scale(s, health.factor(game));
            assertEquals(0, s.inCloud);
            assertEquals(0, s.fogDensity);
            var sky = new AtmosphereSkyMapping.Smoother();
            for (int k = 0; k < 60; k++) sky.step(new AtmosphereSkyMapping.Input(true, 0, 0, false,
                    s.visibilityBlocks, s.inCloud, s.fogDensity, s.fogTopY, 65, 256));
            assertEquals(256, sky.fogEnd());
            assertEquals(WeatherSampler.CLEAR_VISIBILITY, s.visibilityBlocks);
        }
    }

    @Test void fadingAndRecoveryScaleOnlyTheWeatherPartOfExtinction() {
        for (int i = 0; i <= 100; i++) {
            var s = fog();
            double k = i / 100.;
            AtmosphereHealthFade.scale(s, k);
            assertEquals(1 / WeatherSampler.CLEAR_VISIBILITY + k * .15, 1.0 / s.visibilityBlocks, 3e-8);
            var clear = new WeatherSample();
            clear.visibilityBlocks = (float) WeatherSampler.CLEAR_VISIBILITY;
            AtmosphereHealthFade.scale(clear, k);
            assertEquals(WeatherSampler.CLEAR_VISIBILITY, clear.visibilityBlocks);
        }
    }
}
