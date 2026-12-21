package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.fabric.AtmosphereMapPackets.State;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class MapWeatherBufferTests {
    private final PlanetAtmosphereLayer layer = new PlanetAtmosphereLayer();
    private final MapCamera camera = new MapCamera(MapProjection.bounded(16384));

    private MapRaster.Camera pose() {
        return MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
    }

    private State packet(boolean clear) {
        byte[] grid = new byte[16 * 16 * 3];
        if (!clear) for (int i = 0; i < grid.length; i += 3) {
            grid[i] = (byte)220;
            grid[i + 1] = (byte)(i % 173);
            grid[i + 2] = (byte)149;
        }
        return new State(1, "test", 20, 0, 0, 0, 16384, 16, grid, new byte[0], new byte[0]);
    }

    @Test void clearWeatherAfterAnOpaqueSheetLeavesNoGhostPixels() {
        camera.toggleView(false);
        var wet = packet(false);
        var regional = layer.prepare(pose(), wet, 1);
        int[] transfer = regional.pixels();
        assertTrue(Arrays.stream(transfer).anyMatch(v -> v != 0));
        var reading = regional.describe(0, 0, "");
        layer.uploaded(regional);
        camera.toggleView(false);
        var clear = layer.prepare(pose(), packet(true), 2);
        assertSame(transfer, clear.pixels());
        assertEquals(384 * 384, clear.pixels().length);
        assertTrue(Arrays.stream(clear.pixels()).allMatch(v -> v == 0));
        assertSame(wet, layer.displayedAt(regional.camera()));
        assertEquals(reading, regional.describe(0, 0, ""));
    }

    @Test void pendingAndSupersededResultsCannotShareTransferPixels() {
        var wet = packet(false);
        var first = layer.prepare(pose(), wet, 1);
        var original = first.pixels().clone();
        var second = layer.prepare(pose(), packet(true), 2);
        assertNotSame(first.pixels(), second.pixels());
        layer.uploaded(second);
        camera.drag(21, 27, 336, 1);
        camera.zoom(-2, 1, false);
        var third = layer.prepare(pose(), wet, 3);
        assertSame(second.pixels(), third.pixels());
        assertArrayEquals(original, first.pixels());
        assertArrayEquals(PlanetAtmosphereLayer.paint(pose(), wet, 3).pixels(), third.pixels());
        layer.uploaded(third);
        layer.close();
        assertNull(layer.displayedAt(pose()));
        assertNotSame(third.pixels(), layer.prepare(pose(), wet, 4).pixels());
    }

    @Test void globeMarginsAndPolesMatchFreshBuffersAfterRegionalUpload() {
        var wet = packet(false);
        camera.toggleView(false);
        layer.uploaded(layer.prepare(pose(), wet, 1));
        camera.toggleView(false);
        camera.zoom(-3, 1, false);
        for (int z : new int[]{-8192, 8192}) {
            camera.lookAt(0, z, false);
            var rendered = layer.prepare(pose(), wet, 2);
            var expected = PlanetAtmosphereLayer.paint(pose(), wet, 2);
            assertArrayEquals(expected.pixels(), rendered.pixels());
            assertEquals(expected.describe(0, z, ""), rendered.describe(0, z, ""));
            layer.uploaded(rendered);
        }
    }
}
