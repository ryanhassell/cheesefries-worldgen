package org.realisticworldgen.client;

import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.fabric.AtmosphereMapPackets;

import static org.junit.jupiter.api.Assertions.*;

class MapPressureHeadingTests {
    private static final int SIDE = 16384, SIZE = 1024;

    private static AtmosphereMapPackets.Pressure low(int x, int z, int vx, int vz) {
        var wire = ByteBuffer.allocate(AtmosphereMapPackets.SYSTEM_BYTES)
                .putShort((short)(x / 2)).putShort((short)(z / 2)).putShort((short)10000)
                .put((byte)(vx * 4)).put((byte)(vz * 4)).put((byte)-72).put((byte)0);
        return new AtmosphereMapPackets.State(9, "test", 0, 0, 0, 0, SIDE, 16,
                new byte[16 * 16 * 3], new byte[0], wire.array()).pressure(0);
    }

    private static MapRaster.Camera view(double yaw, double pitch, double zoom) {
        return new MapRaster.Camera(false, yaw, pitch, zoom, 0, 0, SIDE * MapCamera.SPAN_AT_UNIT_ZOOM / zoom,
                SIDE, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4, MapProjection.bounded(SIDE));
    }

    // The marker stays on the same face for the next second. Its arrow
    // should agree with that motion even if a later face is also visible.
    private static void check(MapRaster.Camera camera, AtmosphereMapPackets.Pressure low) {
        var pos = PlanetWeatherGlyphs.project(camera, SIZE, low.x(), low.z(), camera.sea());
        double x = PlanetMapCloudOverlayPolicy.drift(low.x(), low.vx(), 0, 1);
        double z = PlanetMapCloudOverlayPolicy.drift(low.z(), low.vz(), 0, 1);
        var next = PlanetWeatherGlyphs.project(camera, SIZE, x, z, camera.sea());
        assertTrue(pos[3] > 0 && next[3] > 0);
        double actual = PlanetWeatherGlyphs.heading(camera, SIZE, low.x(), low.z(), pos, low.vx(), low.vz(), 0);
        double expected = Math.atan2(next[1] - pos[1], next[0] - pos[0]);
        assertEquals(0, Math.IEEEremainder(actual - expected, 2 * Math.PI), Math.toRadians(.1));
    }

    @Test void eastAndWestTracksDoNotTurnOntoTheNextFaceEarly() {
        for (int sign : new int[]{-1, 1}) for (double zoom : new double[]{.65, 1, 1.45})
            check(view(-1.5 * sign, 0, zoom), low(2046 * sign, 2900, sign, 0));
    }

    @Test void approachingThePolarFaceStillTracksTheCurrentMeridian() {
        for (int sign : new int[]{-1, 1})
            check(view(.85, -.4 * sign, 1), low(0, 4094 * sign, 0, sign));
    }

    @Test void disappearingAndHeldPressureCentresStayUnmarked() {
        var cam = view(0, 0, 1);
        var low = low(2046, 0, 1, 0);
        var pos = PlanetWeatherGlyphs.project(cam, SIZE, low.x(), low.z(), cam.sea());
        assertTrue(Double.isNaN(PlanetWeatherGlyphs.heading(cam, SIZE, low.x(), low.z(), pos, 1, 0, 0)));
        assertTrue(Double.isNaN(PlanetWeatherGlyphs.heading(cam, SIZE, low.x(), low.z(), pos, 0, 0, 0)));
        assertTrue(Double.isNaN(PlanetWeatherGlyphs.heading(cam, SIZE, low.x(), low.z(), pos, 0, 1, 60)));
    }
}
