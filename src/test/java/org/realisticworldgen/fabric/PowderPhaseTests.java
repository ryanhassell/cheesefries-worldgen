package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereService.Health;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.WeatherEventState;
import org.realisticworldgen.planet.atmosphere.AtmosColumn;
import org.realisticworldgen.planet.atmosphere.AtmosDiagnostics;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PowderPhaseTests {
    private static WeatherFrame frame(long step, float ground, float aloft) {
        var grid = new AtmosGrid(1, 4, 512, 8, 2048, PlanetConfig.Topology.BOUNDED);
        var state = new AtmosState(step, AtmosState.STEP_TICKS, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        for (int i = 0; i < grid.count(); i++) {
            state.ts[i] = ground;
            state.ta[i] = aloft;
            d.tDay[i] = ground;
            d.precip[i] = .024f;
            d.windX[i] = 22;
            d.hMeanY[i] = 70;
            d.rh[i] = .99f;
            d.cloudLow[i] = 1;
            d.freezing[i] = AtmosColumn.freezing(aloft, ground);
            d.rainFrac[i] = (float) AtmosColumn.liquidFraction(aloft, ground);
        }
        return FrameQuantizer.build(state, d, grid, 847, .25f, .5f, 0);
    }

    private static WeatherEventState event(WeatherSample sample, double fade) {
        var n = AtmosphereWeatherAdapter.natural(sample, fade);
        return AtmosphereWeatherAdapter.classify(AtmosphereWeatherAdapter.powderWeather(sample, n), 0, null, 0).event();
    }

    @Test void strongPelletsAreSolidWaterButCannotStartOrThickenPowder() {
        var snow = frame(10, -8, -16);
        var sleet = frame(11, -8, -10);
        var glaze = frame(12, -2, -10);
        for (int x : new int[]{-1, 0}) {
            var flakes = WeatherSampler.sample(snow, sleet, x, 70, 0, 70, 1000, null);
            assertTrue(PowderSnowStormPolicy.suitable(event(flakes, 1), -8));
            assertFalse(PowderSnowStormPolicy.suitable(event(flakes, 1), -5));
            var pellets = WeatherSampler.sample(snow, sleet, x, 70, 0, 70, 1100, null);
            assertEquals(pellets.snowIntensity, pellets.sleet, 1e-6);
            var all = AtmosphereWeatherAdapter.natural(pellets, 1);
            assertTrue(PowderSnowStormPolicy.suitable(AtmosphereWeatherAdapter.classify(all, 0, null, 0).event(), -8));
            boolean forming = PowderSnowStormPolicy.suitable(event(pellets, 1), -8);
            assertFalse(forming);
            assertEquals(0, SurfaceSnowProjectionService.retainedPowderTarget(0, 8, forming));
            assertEquals(3, SurfaceSnowProjectionService.retainedPowderTarget(3, 8, forming));
            assertEquals(1, SurfaceSnowProjectionService.retainedPowderTarget(3, 1, forming));
            var freezing = WeatherSampler.sample(sleet, glaze, x, 70, 0, 70, 1200, null);
            assertEquals(WeatherEventState.Kind.FREEZING_RAIN, event(freezing, 1).kind());
        }
    }

    @Test void mixedSleetOnlyCountsTheFadedFlakeShare() {
        var snow = frame(10, -8, -16);
        var sleet = frame(11, -8, -10);
        var light = WeatherSampler.sample(snow, sleet, 0, 70, 0, 70, 1010, null);
        assertTrue(PowderSnowStormPolicy.suitable(event(light, 1), -8));
        assertFalse(PowderSnowStormPolicy.suitable(event(light, .8), -8));
        var mixed = WeatherSampler.sample(snow, sleet, 0, 70, 0, 70, 1050, null);
        assertFalse(PowderSnowStormPolicy.suitable(event(mixed, 1), -8));
        var n = AtmosphereWeatherAdapter.natural(mixed, .5);
        var powder = AtmosphereWeatherAdapter.powderWeather(mixed, n);
        assertEquals((mixed.snowIntensity - mixed.sleet) * .5, powder.snow(), 1e-6);
        assertEquals(n.windSpeed(), powder.windSpeed());
        assertEquals(n.rain(), powder.rain());
        var calm = AtmosphereWeatherAdapter.Natural.CALM;
        assertSame(calm, AtmosphereWeatherAdapter.powderWeather(null, calm));
    }

    @Test void heldBlizzardCannotTurnStoredSnowIntoPowderWhenSendingAChunk() {
        var a = frame(10, -8, -16);
        var b = frame(11, -8, -16);
        var ahead = frame(12, -8, -16);
        for (var health : List.of(Health.RUNNING, Health.CATCHING_UP, Health.PAUSED)) {
            var snapshot = new AtmosphereService.AtmosphereSnapshot(health, "", a, b, ahead, 12, 1150, 1000,
                    health == Health.PAUSED ? 500 : Long.MIN_VALUE, 0, 0, 0, 0, 0, 0, 0, 0, null, null, null);
            for (int tick : new int[]{999, 1000, 1150, 1200, 1201, 1500}) {
                var ordinary = AtmosphereWeatherAdapter.sampleAt(snapshot, 8, 70, 8, 70, tick, null);
                assertTrue(PowderSnowStormPolicy.suitable(event(ordinary, 1), -8));
                var local = AtmosphereWeatherAdapter.sampleAt(snapshot, 8, 70, 8, 70, tick, null, true);
                boolean forms = local != null && PowderSnowStormPolicy.suitable(event(local, 1), -8);
                boolean live = health == Health.RUNNING && tick >= 1000 && tick <= 1200;
                assertEquals(live, forms, health + " at " + tick);
                assertEquals(live ? 3 : 0, SurfaceSnowProjectionService.retainedPowderTarget(0, 3, forms));
                assertEquals(live ? 3 : 1, SurfaceSnowProjectionService.retainedPowderTarget(1, 3, forms));
                assertEquals(1, SurfaceSnowProjectionService.retainedPowderTarget(2, 1, forms));
            }
        }
    }
}
