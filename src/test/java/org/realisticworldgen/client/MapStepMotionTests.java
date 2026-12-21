package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.client.MapFramePolicy.Source;
import org.realisticworldgen.client.MapFramePolicy.StepMotion;

import static org.junit.jupiter.api.Assertions.*;

class MapStepMotionTests {
    private static final long MS = 1_000_000L;
    private final Object atlas = new Object();

    private Source source(MapCamera camera) {
        return new Source(atlas, MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4), 0);
    }

    @Test void instantWheelKeepsProgressAcrossBothViewChangesWithoutReenablingEasing() {
        var camera = new MapCamera(MapProjection.bounded(16384));
        var steps = new StepMotion();
        var shown = source(camera);
        long now = 0;
        for (int pass = 0; pass < 2; pass++) {
            camera.toggleView(false);
            for (int frame = 0; frame < 40; frame++) {
                Source submitted = null;
                for (int i = 0; i < 3; i++) {
                    camera.zoomAt(.022, 1, .56, .46, false);
                    steps.note(source(camera).camera(), now);
                    assertFalse(camera.moving());
                    if (i == 0) submitted = source(camera);
                    now += 17 * MS;
                }
                var wanted = source(camera);
                assertFalse(submitted.usable(wanted, shown, camera.moving()));
                assertTrue(submitted.usable(wanted, shown, steps.active(wanted.camera(), now)));
                shown = submitted;
            }
            now += 100 * MS;
            assertFalse(steps.active(source(camera).camera(), now));
        }
    }

    @Test void repeatNeverBypassesTargetSourceOrDirectionChecks() {
        var camera = new MapCamera(MapProjection.wrapped(16384));
        var steps = new StepMotion();
        var shown = source(camera);
        camera.nudge(1, 0, 1, false);
        var submitted = source(camera);
        steps.note(submitted.camera(), 0);
        assertFalse(steps.active(submitted.camera(), 1));
        camera.nudge(-2, 0, 1, false);
        var reversed = source(camera);
        steps.note(reversed.camera(), 33 * MS);
        assertFalse(steps.active(submitted.camera(), 34 * MS));
        assertTrue(steps.active(reversed.camera(), 34 * MS));
        assertFalse(submitted.usable(reversed, shown, true));
        assertFalse(new Source(new Object(), reversed.camera(), 0).usable(reversed, shown, true));
        assertFalse(new Source(atlas, reversed.camera(), 1).usable(reversed, shown, true));
        steps.note(reversed.camera(), 88 * MS); // clamped or duplicate event
        assertFalse(steps.active(reversed.camera(), 108 * MS));
        camera.toggleView(false);
        var flat = source(camera);
        steps.note(flat.camera(), 109 * MS);
        assertFalse(steps.active(flat.camera(), 110 * MS));
        assertFalse(submitted.usable(flat, shown, true));
    }
}
