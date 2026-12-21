package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;

import static org.junit.jupiter.api.Assertions.*;

class MapPoleMotionTests {
    private static final int SIZE = 336;

    private static MapCamera globe(double degrees) {
        var camera = new MapCamera(MapProjection.bounded(16384));
        camera.drag(0, Math.toRadians(degrees) / .012, SIZE, 1);
        return camera;
    }

    private static double offset(MapCamera camera, double x, double z) {
        var view = MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
        return WrappedMap.screen(SIZE, view, x, z)[0] - SIZE * .5;
    }

    @Test void zoomAndDragKeepMovingWithThePointerOnEitherSideOfBothPoles() {
        for (int sign : new int[]{-1, 1}) {
            var camera = globe(sign * 79.5);
            for (int i = 0; i < 24; i++) {
                camera.zoomAt(.05, 1, .5, .5, true);
                camera.update(1. / 60, true);
                double x = camera.centerX(), z = camera.centerZ();
                MapInteraction.drag(camera, 2, 0, SIZE, 1);
                assertTrue(offset(camera, x, z) > 0, "pitch=" + camera.pitch());
                MapInteraction.drag(camera, 0, sign * SIZE * MapCamera.GLOBE_SCALE
                        * camera.globeZoom() * Math.toRadians(1), SIZE, 1);
            }
        }
    }

    @Test void horizontalScrollAndKeysMoveTheViewRightEvenWhenInverted() {
        for (int angle : new int[]{0, 145, -145, 180}) {
            var camera = globe(angle);
            double x = camera.centerX(), z = camera.centerZ();
            camera.nudge(MapInteraction.horizontal(camera, 1), 0, 1, false);
            assertTrue(offset(camera, x, z) < 0);
            camera.setMode(MapCamera.Mode.REGION, false);
            assertEquals(1, MapInteraction.horizontal(camera, 1));
        }
    }

    @Test void stickAndDpadPreserveActionsAndRawInput() {
        for (boolean stick : new boolean[]{false, true}) for (int angle : new int[]{0, -150, 150}) {
            var camera = globe(angle);
            double x = camera.centerX(), z = camera.centerZ();
            float[] axes = {stick ? .8f : 0, 0, 0, 0, -1, -1};
            byte[] buttons = new byte[15];
            buttons[2] = 1;
            if (!stick) buttons[12] = 1;
            var originalAxes = axes.clone();
            var originalButtons = buttons.clone();
            var actions = MapInteraction.gamepad(camera, axes, buttons, null, .05, 1);
            assertTrue(offset(camera, x, z) < 0);
            assertTrue(actions.contains(MapCamera.Action.NEXT_LAYER));
            assertTrue(MapInteraction.gamepad(camera, axes, buttons, buttons, .05, 1).isEmpty());
            assertArrayEquals(originalAxes, axes);
            assertArrayEquals(originalButtons, buttons);
        }
    }
}
