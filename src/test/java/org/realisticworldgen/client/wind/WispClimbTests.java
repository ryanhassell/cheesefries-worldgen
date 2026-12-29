package org.realisticworldgen.client.wind;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WispClimbTests {
    // One wind-trace spawn facing the side of a one-block ridge. Its curl begins mid-climb.
    private static final long FIELD = -729895490L;

    @Test void curlClimbsOverTheLipWithoutRecordingAnInteriorTrail() {
        var field = new WispField(FIELD);
        double x = -17.75381808, y = 68.01293011, z = 8.11132634;
        field.advance(.075, 0);
        var path = new WispPath(7195707292257183395L, x, y, z, .075, field.turbulence(x, y, z, 1570));
        WispPath.Solid ridge = (px, py, pz) -> px >= 0 && px < 1 && py < 70;
        double[] point = new double[3];
        boolean above = false;
        for (int step = 1; step <= 44; step++) {
            field.advance(.075, 0);
            assertTrue(path.step(field, .075, 0, .5, 65.62, -9.5, 1570 + step, 1, ridge));
            for (int q = 1; q <= WispTuning.SUBSAMPLES; q++) {
                path.sample(q, point);
                assertFalse(ridge.at(point[0], point[1], point[2]), "inside ridge on step " + step);
                if (point[0] >= 0 && point[0] < 1 && point[1] >= 70) above = true;
            }
        }
        assertTrue(above && path.headX() > 1 && !path.dying());
    }

    @Test void aCeilingOverTheLastClearPositionBlocksTheClimb() {
        var field = new WispField(FIELD);
        var path = new WispPath(61, -.15, 66.8, .5, .075, 0);
        field.advance(.075, 0);
        assertTrue(path.step(field, .075, 0, 0, 65, -8, 1, 1,
                (x, y, z) -> x >= 0 ? y < 68 : y >= 67));
        assertTrue(path.dying());
        assertEquals(-.15, path.headX());
        assertEquals(66.8, path.headY());
        assertEquals(1 + WispTuning.FADE_OUT, path.lifetime());
    }

    @Test void anUnloadedColumnStillStopsAtTheNearSide() {
        var field = new WispField(FIELD);
        var path = new WispPath(61, -.15, 66.8, .5, .075, 0);
        field.advance(.075, 0);
        assertTrue(path.step(field, .075, 0, 0, 65, -8, 1, 1, (x, y, z) -> x >= 0));
        assertTrue(path.dying());
        assertEquals(-.15, path.headX());
        assertEquals(66.8, path.headY());
    }
}
