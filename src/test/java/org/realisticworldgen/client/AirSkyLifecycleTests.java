package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AirSkyLifecycleTests {
    private static final SandLook.Wall WALL = new SandLook.Wall(0, 0, 0, 0, 1, 0, 64, 1, 1, 1, 1);

    @Test void levelChangeDropsThePreviousSurveyButKeepsTheNewLevelsFirstWall() {
        var state = new Air.State();
        var coast = new Object();
        var desert = new Object();
        try {
            state.beginLevel(null, coast);
            state.seaFog = .75;
            state.beginLevel(coast, coast);
            assertEquals(.75, state.seaFog);

            state.beginLevel(coast, desert);
            assertEquals(0, state.seaFog);
            SandLook.set(WALL, 0);
            state.beginLevel(desert, desert);
            assertSame(WALL, SandLook.wall());
            AirSky.tickEventFog(null, false, false, true);
            assertEquals(AirSky.EASE, AirSky.eventDust());
        } finally {
            AirSky.forget();
        }
    }

    @Test void goingUnderwaterUnpublishesTheDustWallBeforeReturning() {
        var state = new Air.State();
        state.underwater = true;
        try {
            SandLook.set(WALL, 0);
            assertEquals(0, new WindAir().want(state));
            assertNull(SandLook.wall());
            assertTrue(Double.isNaN(SandLook.wallDistance));
            assertEquals(0, AirSky.eventFog(null, false, false, true).obscurity());
        } finally {
            SandLook.clear();
        }
    }

    @Test void leavingADustWallClearsTintAndSkySuppressionBeforeTheNextTick() {
        AirSky.forget();
        try {
            SandLook.set(WALL, 0);
            for (int tick = 0; tick < 81; tick++) AirSky.tickEventFog(null, false, false, true);
            assertEquals(1, AirSky.eventDust());
            assertEquals(0, AtmosphereSkyMapping.dryLevel(.8, AirSky.eventDust()));

            AirSky.forget();
            assertEquals(0, AirSky.eventDust());
            assertNull(SandLook.wall());
            assertTrue(Double.isNaN(SandLook.wallDistance));
            AirSky.tickEventFog(null, false, false, true);
            assertEquals(0, AirSky.eventDust());
            assertEquals(.8, AtmosphereSkyMapping.dryLevel(.8, AirSky.eventDust()));
        } finally {
            AirSky.forget();
        }
    }
}
