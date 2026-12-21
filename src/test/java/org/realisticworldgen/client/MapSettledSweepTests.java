package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.client.MapFramePolicy.Source;
import org.realisticworldgen.client.MapFramePolicy.StepMotion;

import static org.junit.jupiter.api.Assertions.*;

class MapSettledSweepTests {
    private static final long MS = 1_000_000L;
    private final Object atlas = new Object();

    private Source source(MapCamera camera) {
        return new Source(atlas, MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4), 0);
    }

    @Test void easedTrackpadCanSettleOnEveryFrameWhileTheWorkerRenders() {
        for (boolean pinch : new boolean[]{true, false}) {
            var camera = new MapCamera(MapProjection.bounded(16384));
            camera.lookAt(1200.5, -2349.5, false);
            var steps = new StepMotion();
            var shown = source(camera);
            Source submitted = null;
            for (int i = 0; i < 224; i++) {
                long now = 15 * MS * i;
                if (pinch) camera.zoomAt(.004, 1, .5, .5, true);
                else camera.nudge(-.0005, 0, 1, true);
                steps.pending(true);
                camera.update(1.0 / 65, true);
                var wanted = source(camera);
                assertTrue(steps.settled(camera));
                steps.note(wanted.camera(), now);
                assertFalse(steps.settled(camera));
                if (i == 0) assertFalse(steps.active(wanted.camera(), now));
                if (i % 4 == 0) submitted = wanted;
                if (i % 4 == 3) {
                    assertFalse(submitted.usable(wanted, shown, camera.moving()));
                    assertTrue(submitted.usable(wanted, shown, steps.active(wanted.camera(), now)));
                    assertFalse(steps.active(wanted.camera(), now + 75 * MS));
                    shown = submitted;
                }
            }
        }
    }

    @Test void ordinaryEasingIdleAndInstantInputDoNotCountAsSettledSteps() {
        var camera = new MapCamera(MapProjection.bounded(16384));
        var steps = new StepMotion();
        camera.zoomAt(.12, 1, .5, .5, true);
        steps.pending(true);
        camera.update(1.0 / 65, true);
        assertTrue(camera.moving());
        assertFalse(steps.settled(camera));
        camera.update(1, false);
        assertFalse(camera.moving());
        assertFalse(steps.settled(camera));
        steps.pending(true);
        steps.pending(false);
        assertFalse(steps.settled(camera));
    }
}
