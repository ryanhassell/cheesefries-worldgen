package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereMapPackets.*;

class MapStormReadoutTests {
    private static Storm packet(int kind, int intensity, int vx, int vz) {
        byte[] mark = new byte[CELL_BYTES];
        mark[6] = (byte) vx;
        mark[7] = (byte) vz;
        mark[8] = (byte) kind;
        mark[9] = (byte) intensity;
        return new State(1, "test", 100, 0, 8192, 0, 16384, 32,
                new byte[32 * 32 * 3], mark, new byte[0]).storm(0);
    }

    @Test void equalTravelDoesNotMaskDifferentCoreRates() {
        for (double rate : new double[]{.004, .060}) {
            int code = FrameQuantizer.logCode(rate, FrameQuantizer.RATE_X0, new FrameQuantizer.Tally());
            var info = PlanetWeatherGlyphs.readout(packet(2, code, 15, -20), 1);
            assertEquals("Supercell", info.title());
            assertEquals(rate < .01 ? "Core  4 mm/h" : "Core  60 mm/h", info.intensity());
            assertEquals("Moves NE  5 m/s", info.motion());
        }
        assertEquals("Core  <1 mm/h", PlanetWeatherGlyphs.readout(packet(3, 1, 0, 0), 1).intensity());
    }

    @Test void peakWindAndTrackUseSeparatePacketFields() {
        var info = PlanetWeatherGlyphs.readout(packet(CYCLONE, 55, 15, -20), 1);
        assertEquals("Hurricane 3", info.title());
        assertEquals("Peak wind  55 m/s", info.intensity());
        assertEquals("Moves NE  5 m/s", info.motion());
        var funnel = PlanetWeatherGlyphs.readout(packet(TORNADO, 75, 0, 0), 1);
        assertEquals("Peak wind  75 m/s", funnel.intensity());
        assertEquals("No track shown", funnel.motion());
    }

    @Test void cappedMotionDoesNotSuggestContinuedTravel() {
        var storm = packet(WATERSPOUT, 27, -3, 0);
        double cap = PlanetMapCloudOverlayPolicy.MAX_EXTRAPOLATION_SECONDS;
        assertEquals("Moves W  0.6 m/s", PlanetWeatherGlyphs.readout(storm, cap - .01).motion());
        assertEquals("Track held", PlanetWeatherGlyphs.readout(storm, cap).motion());
        assertEquals("No track shown", PlanetWeatherGlyphs.readout(packet(1, 32, 2, 0), 1).motion());
    }

    @Test void geographicTravelSurvivesTheSeamAndInvertedGlobe() {
        var storm = packet(2, 32, 20, 0);
        var camera = new MapCamera(MapProjection.wrapped(16384));
        camera.drag(0, Math.PI / .012, 336, 1);
        for (boolean flat : new boolean[]{false, true}) {
            if (flat) {
                camera.setMode(MapCamera.Mode.REGION, false);
                camera.lookAt(8191, 0, false);
            }
            var pose = MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
            for (int x : new int[]{8191, 8193}) {
                var p = PlanetWeatherGlyphs.project(pose, 1024, x, 0, 63);
                double arrow = PlanetWeatherGlyphs.heading(pose, 1024, x, 0, p, storm.vx(), 0, 1);
                assertEquals(flat ? 1 : -1, Math.cos(arrow), 1e-6);
                assertEquals("Moves E  4 m/s", PlanetWeatherGlyphs.readout(storm, 1).motion());
            }
        }
    }
}
