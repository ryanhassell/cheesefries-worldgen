package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.client.MapFramePolicy.Source;
import org.realisticworldgen.client.MapFramePolicy.StepMotion;

import static org.junit.jupiter.api.Assertions.*;

class MapSpacedStepTests {
    private static final long MS = 1_000_000L;
    private final Object atlas = new Object();

    private Source source(MapCamera camera) {
        return new Source(atlas, MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4), 0);
    }

    @Test void sustainedWheelAcceptsProgressWhenEachRasterFinishesAtTheNextInput() {
        for (boolean flat : new boolean[]{false, true}) {
            for (boolean ease : new boolean[]{false, true}) {
                var camera = new MapCamera(MapProjection.bounded(16384));
                if (flat) camera.toggleView(false);
                var steps = new StepMotion();
                Source shown = source(camera), worker = null;
                int updates = 0;
                for (int i = 0; i < 60; i++) {
                    long now = i * 100 * MS;
                    camera.zoomAt(ease ? .004 : .009, 1, .5, .5, ease);
                    camera.update(1.0 / 60, ease);
                    assertFalse(camera.moving());
                    var wanted = source(camera);
                    steps.note(wanted.camera(), now);
                    // A 95 ms job polled every 16.67 ms is ready on draw six.
                    if (worker != null && worker.usable(wanted, shown, steps.active(wanted.camera(), now))) {
                        shown = worker;
                        updates++;
                    }
                    worker = wanted;
                }
                assertEquals(59, updates);
                assertTrue(worker.usable(source(camera), shown, false));
            }
        }
    }

    @Test void slowerRepeatsStillExpirePromptlyAndNeverAcceptBackwardsProgress() {
        var camera = new MapCamera(MapProjection.wrapped(16384));
        var steps = new StepMotion();
        var shown = source(camera);
        camera.nudge(1, 0, 1, false);
        var old = source(camera);
        steps.note(old.camera(), 0);
        camera.nudge(-2, 0, 1, false);
        var goal = source(camera);
        steps.note(goal.camera(), 100 * MS);
        assertTrue(steps.active(goal.camera(), 133 * MS));
        assertFalse(old.usable(goal, shown, true));
        steps.note(goal.camera(), 160 * MS);
        assertFalse(steps.active(goal.camera(), 175 * MS));
        camera.nudge(1, 0, 1, false);
        steps.note(source(camera).camera(), 250 * MS);
        assertFalse(steps.active(source(camera).camera(), 250 * MS));
    }
}
