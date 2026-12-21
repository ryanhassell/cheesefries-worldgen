package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.ThermometerReading.elevationAboveClimate;
import static org.realisticworldgen.fabric.ThermometerReading.planetAirCelsius;

class CoastalTemperatureTests {
    @Test void aWarmShoreDoesNotFreezeOverDeepWater() {
        for (float bed : new float[]{-37, 3, 43, 62.75f, 63}) {
            double air = planetAirCelsius(4, elevationAboveClimate(bed, 63, 63));
            assertEquals(4, air);
            assertFalse(RainPuddlePolicy.freezes(air));
            assertTrue(RainPuddlePolicy.freezes(planetAirCelsius(-3, elevationAboveClimate(bed, 63, 63))));
        }
    }

    @Test void temperatureHistoryUsesTheSameWaterlineForFreezingAndThawing() {
        // Bounded seed 847, (1984,63,-1728) at tick 1410000. The bed used to add 9.39 C of cooling.
        long boundary = 1_392_000;
        double elevation = elevationAboveClimate(-41.29f, 63, 63);
        double now = planetAirCelsius(3.954, elevation);
        double yesterday = planetAirCelsius(3.740, elevation);
        double before = planetAirCelsius(2.407, elevation);
        assertFalse(SeasonalIceService.settledCold(boundary, now, yesterday, before));
        assertTrue(SurfaceWeatherThawService.settledWarmth(boundary, now, yesterday, before));
        assertTrue(SurfaceWeatherThawService.settledGeneratedWarmth(boundary, now, yesterday, before));
        double cold = planetAirCelsius(-4, elevation);
        assertTrue(SeasonalIceService.settledCold(boundary, cold, cold, cold));
        assertFalse(SurfaceWeatherThawService.settledWarmth(boundary, cold, cold, cold));
    }

    @Test void onlyAirAboveConfiguredWaterlineCoolsTheSite() {
        for (int sea : new int[]{32, 63, 96}) {
            float bed = sea - 40;
            assertEquals(0, elevationAboveClimate(bed, sea, sea - 1));
            assertEquals(0, elevationAboveClimate(bed, sea, sea));
            assertEquals(1, elevationAboveClimate(bed, sea, sea + 1));
            assertEquals(-5, planetAirCelsius(4, elevationAboveClimate(bed, sea, sea + 100)), 1e-6);
            assertEquals(-3, elevationAboveClimate(bed, sea, sea - 43));
        }
    }

    @Test void dryLandKeepsItsSignedFractionalOffset() {
        for (float height : new float[]{63, 63.25f, 88.23f, 270.44f}) {
            for (int y : new int[]{-20, 62, 63, 64, 80, 320}) {
                assertEquals((double)(y - height), elevationAboveClimate(height, 63, y));
            }
        }
    }
}
