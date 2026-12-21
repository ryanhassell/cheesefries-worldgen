package org.realisticworldgen.client;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.fabric.AtmosphereMapPackets.State;

import static org.junit.jupiter.api.Assertions.*;

class MapCloudReliefTests {
    private static final int SIDE = 16384, SIZE = 384, SNOW = 0xffd9dee9;

    @Test void brokenLowDeckHasVisibleReliefAgainstSnowInBothViews() {
        var camera = new MapCamera(MapProjection.bounded(SIDE));
        camera.lookAt(1200.5, -2349.5, false);
        byte[] layers = new byte[32 * 32 * 3];
        for (int i = 0; i < layers.length; i += 3) layers[i] = 110;
        var sky = new State(1, "test", 0, 0, 0, 0, SIDE, 32, layers, new byte[0], new byte[0]);
        for (boolean flat : new boolean[]{false, true}) {
            if (flat) {
                camera.setMode(MapCamera.Mode.REGION, false);
                camera.zoomTo(SIDE, false);
                camera.lookAt(0, 0, false);
            }
            var view = MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
            int[] pixels = new int[SIZE * SIZE];
            Arrays.fill(pixels, SNOW);
            PlanetWeatherRaster.paint(pixels, SIZE, view, sky);
            // Use the middle 80% of the green channel so a few bright
            // silhouette pixels cannot satisfy the contrast check.
            int[] green = Arrays.stream(pixels).filter(p -> p != SNOW).map(p -> p >>> 8 & 255).sorted().toArray();
            assertTrue(green.length > pixels.length / 4);
            int range = green[green.length * 9 / 10] - green[green.length / 10];
            assertTrue(range >= 18, "flat=" + flat + " contrast=" + range);
        }
    }
}
