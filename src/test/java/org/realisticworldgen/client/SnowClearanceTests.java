package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.atmosphere.WeatherSample;

import static org.junit.jupiter.api.Assertions.*;

class SnowClearanceTests {
    @Test void snowCanEnterTheSpaceUnderALoweredCellOnARidge() {
        var weather = new WeatherSample();
        weather.cloudBaseY = 178.15f;
        double ceiling = AtmospherePrecipitation.Forms.of(weather, 0, 174).ceilingY();
        double eye = 175.62;
        int open = 0;
        for (int i = 0; i < 512; i++) {
            var original = LocalSnow.sample(i, 0, 8, eye, 8, 0, 0);
            var flake = LocalSnow.sample(i, 0, 8, eye, 8, 0, 0, false, ceiling);
            assertTrue(original.y() > ceiling);
            assertEquals(original.x(), flake.x());
            assertEquals(original.z(), flake.z());
            assertEquals(original.dy(), flake.dy());
            assertTrue(flake.y() > eye);
            if (flake.y() >= ceiling) continue;
            assertFalse(LocalSnow.candidateVisible(false, 174, flake.y()));
            assertFalse(LocalSnow.candidateVisible(true, 180, flake.y()));
            if (LocalSnow.candidateVisible(true, 174, flake.y())) open++;
        }
        assertTrue(open > 0 && open < 128, "keep a sparse share without packing the whole column below the base");
    }

    @Test void ampleSpaceAndBlizzardTrajectoriesKeepTheOriginalLayout() {
        for (int i = 0; i < 64; i++) {
            assertEquals(LocalSnow.sample(24, i, -3, 88, 7, .4, -.12),
                    LocalSnow.sample(24, i, -3, 88, 7, .4, -.12, false, 96));
            assertEquals(LocalSnow.sample(24, i, -3, 88, 7, .4, -.12, true),
                    LocalSnow.sample(24, i, -3, 88, 7, .4, -.12, true, 90));
        }
    }
}
