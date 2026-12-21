package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.MapStyle;
import org.realisticworldgen.fabric.AtmosphereMapPackets.State;

import static org.junit.jupiter.api.Assertions.*;

class MapRadarGridReuseTests {
    private static final int SIDE = 65536;
    private final PlanetAtmosphereLayer layer = new PlanetAtmosphereLayer();
    private final MapCamera camera = new MapCamera(MapProjection.wrapped(SIDE));

    private static State packet(int seed) {
        byte[] sky = new byte[64 * 64 * 3];
        for (int i = 0; i < sky.length; i++) sky[i] = (byte)(i * 13 + seed);
        return new State(1, "test", 100, 0, 0, 0, SIDE, 64, sky, new byte[0], new byte[0]);
    }

    private static MapRaster.Camera pose(MapCamera c) {
        return MapRaster.Camera.of(c, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
    }

    // Observe the large allocation without exposing the backing array in production.
    private static Object grid(PlanetAtmosphereLayer.Frame f) throws ReflectiveOperationException {
        var data = f.field().getClass().getDeclaredField("data");
        data.setAccessible(true);
        return data.get(f.field());
    }

    private PlanetAtmosphereLayer.Frame check(MapCamera c, State packet) {
        var prepared = layer.prepare(pose(c), packet, 3);
        var fresh = PlanetAtmosphereLayer.paint(pose(c), packet, 3);
        assertArrayEquals(fresh.pixels(), prepared.pixels());
        for (int z : new int[]{-32767, -30, 120, 32767})
            assertEquals(fresh.describe(201, z, ""), prepared.describe(201, z, ""));
        layer.uploaded(prepared);
        return prepared;
    }

    @Test void rotationAndPinchReuseOnlyTheGridAndPreserveOldHover() throws Exception {
        var data = packet(17);
        var first = check(camera, data);
        var reading = first.describe(1500, -32500, "");
        for (int step : new int[]{2, -4, 3}) {
            camera.zoomAt(step, 1, .41, .63, false);
            camera.nudge(MapInteraction.horizontal(camera, -.32), 0, 1, false);
            var moved = check(camera, data);
            assertTrue(grid(first) == grid(moved), "A camera change rebuilt the packet grid");
            assertEquals(reading, first.describe(1500, -32500, ""));
        }
    }

    @Test void replacementPacketModePaddingAndResetInvalidateTheGrid() throws Exception {
        var a = check(camera, packet(1));
        var replacement = packet(57); // Same token, dimensions and tick, different observations.
        var b = check(camera, replacement);
        assertNotSame(grid(a), grid(b));
        camera.toggleView(false);
        var flat = check(camera, replacement);
        assertNotSame(grid(b), grid(flat));
        var bounded = new MapCamera(MapProjection.bounded(SIDE));
        bounded.toggleView(false);
        var cropped = check(bounded, replacement);
        assertNotSame(grid(flat), grid(cropped));
        layer.reset();
        assertNotSame(grid(cropped), grid(check(bounded, replacement)));
    }
}
