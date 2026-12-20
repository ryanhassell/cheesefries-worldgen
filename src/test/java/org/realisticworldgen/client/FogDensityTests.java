package org.realisticworldgen.client;

import net.minecraft.client.renderer.fog.FogData;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FogDensityTests {
    @Test void firstChangedFloatAtMaximumDensityMovesEachDistanceByOnlyTwoSteps() {
        var fog = new FogData();
        fog.environmentalStart = 128;
        fog.environmentalEnd = 1024;
        fog.skyEnd = 256;
        fog.cloudEnd = 2048;
        var vanilla = FogDensity.Snapshot.of(fog);
        fog.environmentalStart = Math.nextDown(vanilla.start());
        fog.environmentalEnd = Math.nextDown(vanilla.end());
        fog.skyEnd = Math.nextDown(vanilla.skyEnd());
        fog.cloudEnd = Math.nextDown(vanilla.cloudEnd());
        FogDensity.scale(fog, vanilla, 2, 0);
        assertEquals(Math.nextDown(Math.nextDown(vanilla.start())), fog.environmentalStart);
        assertEquals(Math.nextDown(Math.nextDown(vanilla.end())), fog.environmentalEnd);
        assertEquals(Math.nextDown(Math.nextDown(vanilla.skyEnd())), fog.skyEnd);
        assertEquals(Math.nextDown(Math.nextDown(vanilla.cloudEnd())), fog.cloudEnd);
    }

    @Test void increasingFogNeverClearsTheViewOrJumpsAtTheTransitionToDenseFog() {
        for (int step = 0; step <= 40; step++) {
            double density = step / 20.0;
            float floor = FogDensity.minEnd(0, density);
            float previous = 1024;
            for (int distance = 1024; distance >= 0; distance--) {
                float end = FogDensity.end(1024, distance, density, floor);
                assertTrue(end >= floor && end <= previous);
                if (density >= 1) assertTrue(previous - end <= density + .0001);
                if (density == 0 || distance == 1024) assertEquals(1024, end);
                if (density == 1) assertEquals(Math.max(floor, distance), end);
                previous = end;
            }
        }
    }

    @Test void establishedFogKeepsSliderLimitsAndVanillaCanAlreadyBeCloser() {
        assertEquals(88, FogDensity.end(320, 44, .5, 24));
        assertEquals(44, FogDensity.end(320, 44, Double.NaN, 24));
        assertEquals(22, FogDensity.end(320, 44, 2, 12));
        assertEquals(12, FogDensity.end(320, 8, 2, FogDensity.minEnd(0, 2)));
        assertEquals(4, FogDensity.end(320, 2, 2, FogDensity.minEnd(1, 2)));
        assertEquals(3, FogDensity.end(3, 2, 2, FogDensity.minEnd(1, 2)));
    }
}
