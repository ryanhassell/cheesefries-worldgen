package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.MapStyle;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereMapPackets.*;

class PlanetStormMotionTests {
    private static final int SIZE = 256, SIDE = 16384;

    private static MapRaster.Camera view(boolean flat, double yaw, double pitch) {
        return new MapRaster.Camera(flat, yaw, pitch, 1, flat ? SIDE / 2 : 0, 0, SIDE,
                SIDE, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 0, MapProjection.wrapped(SIDE));
    }

    private static double heading(MapRaster.Camera cam, double x, double z, double vx, double vz, double age) {
        var pos = MapRaster.screen(SIZE, cam, x, z, cam.sea());
        return PlanetWeatherGlyphs.heading(cam, SIZE, x, z, pos, vx, vz, age);
    }

    @Test void onlySupercellsAndVorticesGetTheAccent() {
        assertFalse(PlanetWeatherGlyphs.severe(null)); // pressure centre
        for (int kind = 0; kind <= WATERSPOUT; kind++) {
            var storm = new Storm(0, 0, 2, 0, 150, kind, 1, 90, 0, 1);
            assertEquals(kind == 2 || kind == CYCLONE || kind == TORNADO || kind == WATERSPOUT,
                    PlanetWeatherGlyphs.severe(storm));
        }
    }

    @Test void movementComesFromWireVelocityEvenAtTheWrap() {
        byte[] mark = new byte[12];
        mark[6] = 6;
        mark[7] = -8;
        mark[8] = TORNADO;
        mark[9] = 80;
        var storm = new State(1, "test", 0, 0, SIDE / 2, 0, SIDE, 16,
                new byte[16 * 16 * 3], mark, new byte[0]).storm(0);
        var cam = view(true, 0, 0);
        assertEquals(Math.atan2(-4, 3), heading(cam, storm.x(), storm.z(), storm.vx(), storm.vz(), 1), 1e-9);
        assertEquals(0, heading(cam, SIDE / 2, 0, 1, 0, 0));
        assertEquals(Math.PI / 2, heading(cam, SIDE / 2, 0, 0, 3, 0));
    }

    @Test void stationaryHeldOrExpiredPositionsHaveNoPointer() {
        var cam = view(true, 0, 0);
        for (double speed : new double[]{0, .4, Double.NaN, Double.POSITIVE_INFINITY})
            assertTrue(Double.isNaN(heading(cam, SIDE / 2, 0, speed, 0, 0)));
        double cap = PlanetMapCloudOverlayPolicy.MAX_EXTRAPOLATION_SECONDS;
        assertEquals(Math.PI, heading(cam, SIDE / 2, 0, -.5, 0, cap - .01));
        assertTrue(Double.isNaN(heading(cam, SIDE / 2, 0, 20, 0, cap)));
    }

    @Test void hoveringACalloutNeverRedirectsTheProjectedTrack() {
        var cam = view(true, 0, 0);
        var origin = MapRaster.screen(SIZE, cam, SIDE / 2, 0, cam.sea());
        int y = (int) origin[1];
        assertNotEquals(y, HazardMarker.calloutY(128, y, 128, y, SIZE));
        assertEquals(0, PlanetWeatherGlyphs.heading(cam, SIZE, SIDE / 2, 0, origin, 8, 0, 5));
        assertEquals(y, origin[1]);
    }

    @Test void globeHeadingFollowsTheVisibleTrackAndStopsAtTheLimb() {
        var cam = view(false, .44, .51);
        var p = MapRaster.screen(SIZE, cam, 0, 0, cam.sea());
        var q = MapRaster.screen(SIZE, cam, 1, 0, cam.sea());
        double direction = heading(cam, 0, 0, 3, 0, 0);
        assertTrue(Math.abs(direction) > .05);
        assertEquals(Math.atan2(q[1] - p[1], q[0] - p[0]), direction, 1e-8);
        var front = view(false, 0, 0);
        assertTrue(Double.isNaN(heading(front, SIDE / 4 - 1, 0, 1, 0, 0)));
        assertTrue(Double.isNaN(heading(front, SIDE / 2, 0, 1, 0, 0)));
        assertTrue(Double.isFinite(heading(front, SIDE / 4 - 1, 0, 0, 1, 0)));
    }
}
