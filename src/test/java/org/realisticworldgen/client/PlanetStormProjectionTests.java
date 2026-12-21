package org.realisticworldgen.client;

import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.fabric.AtmosphereMapPackets;

import static org.junit.jupiter.api.Assertions.*;

class PlanetStormProjectionTests {
    private static final int SIDE = 16384, SIZE = 1024;

    private static MapRaster.Camera view(boolean wrapped, boolean flat, double x, double z) {
        var c = new MapCamera(wrapped ? MapProjection.wrapped(SIDE) : MapProjection.bounded(SIDE));
        if (flat) c.setMode(MapCamera.Mode.REGION, false);
        c.lookAt(x, z, false);
        return MapRaster.Camera.of(c, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
    }

    @Test void shiftedWholePacketKeepsItsStormOnTheCorrectHemisphere() {
        for (int sign : new int[]{-1, 1}) {
            int z = sign * 3328;
            var mark = ByteBuffer.allocate(12);
            mark.putShort((short)128).putShort((short)(-sign * 3456)).putShort((short)1200);
            mark.put((byte)15).put((byte)40).put((byte)AtmosphereMapPackets.CYCLONE).put((byte)52);
            var packet = new AtmosphereMapPackets.State(1, "test", 100, 0, 0, -sign * 6144, SIDE, 32,
                    new byte[32 * 32 * 3], mark.array(), new byte[0]);
            var s = packet.storm(0);
            assertEquals(z - sign * SIDE, s.z());
            var sky = new PlanetAtmosphereLayer();
            var globe = view(true, false, 256, z);
            sky.receive(packet, globe.surface(), 0);
            assertSame(packet, sky.select(globe, 1).data());
            for (var cam : new MapRaster.Camera[]{globe, view(true, true, 256, z)}) {
                var centre = PlanetWeatherGlyphs.project(cam, SIZE, s.x(), s.z(), cam.sea());
                var expected = MapRaster.screen(SIZE, cam, 256, z, cam.sea());
                assertArrayEquals(expected, centre, 1e-8);
                assertEquals(1, centre[3]);
                assertEquals(PlanetWeatherGlyphs.heading(cam, SIZE, 256, z, expected, s.vx(), s.vz(), 0),
                        PlanetWeatherGlyphs.heading(cam, SIZE, s.x(), s.z(), centre, s.vx(), s.vz(), 0), 1e-8);
            }
            var opposite = view(true, false, 256 - SIDE / 2, -z);
            assertEquals(0, PlanetWeatherGlyphs.project(opposite, SIZE, s.x(), s.z(), opposite.sea())[3]);
        }
    }

    @Test void driftAndWindRadiusUseTheSameFoldAtBothPoles() {
        for (int sign : new int[]{-1, 1}) {
            double z = PlanetMapCloudOverlayPolicy.drift(sign * 8160, sign * 10, 20, 4);
            var globe = view(true, false, 0, -sign * 8174);
            var flat = view(true, true, 0, sign * 8160);
            assertArrayEquals(MapRaster.screen(SIZE, flat, 0, z, 63),
                    PlanetWeatherGlyphs.project(flat, SIZE, 0, z, 63), 1e-8);
            for (double offset : new double[]{-128, 0, 128}) {
                double part = z + offset;
                double expected = Math.abs(part) >= SIDE / 2 ? part - sign * SIDE : part;
                assertArrayEquals(MapRaster.screen(SIZE, globe, 0, expected, 71),
                        PlanetWeatherGlyphs.project(globe, SIZE, 0, part, 71), 1e-8);
            }
        }
    }

    @Test void boundedHaloDoesNotReenterOverLandButTheInBoundsContourSurvives() {
        for (boolean flat : new boolean[]{true, false}) {
            var cam = view(false, flat, 0, 8180);
            assertNull(PlanetWeatherGlyphs.project(cam, SIZE, 0, 8192, 63));
            assertNull(PlanetWeatherGlyphs.project(cam, SIZE, -8193, 0, 63));
            assertEquals(1, PlanetWeatherGlyphs.project(cam, SIZE, 0, 8200 - 128, 71)[3]);
            assertNotNull(PlanetWeatherGlyphs.project(cam, SIZE, -8192, -8192, 63));
        }
    }
}
