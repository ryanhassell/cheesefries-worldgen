package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.client.MapFramePolicy.PendingPreview;

import static org.junit.jupiter.api.Assertions.*;

class MapPendingPreviewTests {
    private static MapRaster.Camera pose(MapCamera camera) {
        return MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
    }

    @Test void wheelKeepsLastReachableAnchorWhenAnOlderRasterArrives() {
        for (int direction : new int[]{-1, 1}) {
            var camera = new MapCamera(MapProjection.wrapped(16384));
            camera.setMode(MapCamera.Mode.REGION, false);
            camera.zoomTo(1024, false);
            camera.lookAt(8184, -8184, false);
            double x = .75, z = .25;
            var bitmap = pose(camera);
            var point = WrappedMap.pick(1024, bitmap, 1024*x, 1024*z);
            var waiting = new PendingPreview();
            waiting.begin(bitmap);
            MapRaster.Camera reachable = null;
            for (int i = 0; i < 21; i++) {
                if (i % 3 == 0) camera.zoomAt(direction, 1, x, z, true);
                camera.update(1./65, true);
                var sample = pose(camera);
                waiting.observe(sample);
                if (MapFramePolicy.preview(bitmap, sample) != null) reachable = sample;
            }
            var wanted = pose(camera);
            assertNull(MapFramePolicy.preview(bitmap, wanted));
            var shown = waiting.handoff(bitmap, wanted);
            assertSame(reachable, shown);
            assertNotEquals(bitmap, shown);
            var preview = MapFramePolicy.preview(bitmap, shown);
            assertNotNull(preview);
            assertEquals(x, preview.x() + x * preview.scale(), 1e-9);
            assertEquals(z, preview.y() + z * preview.scale(), 1e-9);
            assertArrayEquals(point, WrappedMap.pick(1024, shown, 1024*x, 1024*z), 1e-7);
            assertEquals(x, PlanetAtmosphereLayer.start(shown, shown.centerX()-bitmap.centerX(), 1024)
                    + x * shown.span()/1024, 1e-9);
        }
    }

    @Test void continuousDragNeverRewindsToTheSubmittedCentre() {
        var camera = new MapCamera(MapProjection.wrapped(16384));
        camera.setMode(MapCamera.Mode.REGION, false);
        camera.lookAt(-8170, 0, false);
        camera.zoomTo(1024, false);
        var bitmap = pose(camera);
        var waiting = new PendingPreview();
        waiting.begin(bitmap);
        for (int i = 0; i < 7; i++) {
            MapInteraction.drag(camera, 12, 0, 336, 1);
            waiting.observe(pose(camera));
        }
        var shown = waiting.handoff(bitmap, pose(camera));
        assertEquals(-5*12*1024./336, WrappedMap.offset(bitmap, shown.centerX()-bitmap.centerX()), 1e-8);
    }

    @Test void tickKeepsAReachableGoalButRejectsReversalsOtherJobsAndViewChanges() {
        var camera = new MapCamera(MapProjection.bounded(16384));
        camera.setMode(MapCamera.Mode.REGION, false);
        camera.zoomTo(1024, false);
        camera.lookAt(0, 0, false);
        var bitmap = pose(camera);
        var waiting = new PendingPreview();
        waiting.begin(bitmap);
        camera.lookAt(180, 0, false);
        var reachable = pose(camera);
        assertSame(reachable, waiting.handoff(bitmap, reachable));
        waiting.observe(reachable);
        camera.lookAt(-300, 0, false);
        assertSame(bitmap, waiting.handoff(bitmap, pose(camera)));
        camera.lookAt(300, 0, false);
        var goal = pose(camera);
        var another = pose(camera);
        assertSame(another, waiting.handoff(another, goal));
        camera.toggleView(false);
        waiting.observe(pose(camera));
        assertSame(bitmap, waiting.handoff(bitmap, goal));
        waiting.begin(pose(camera));
        waiting.observe(goal);
        assertSame(bitmap, waiting.handoff(bitmap, goal));
    }
}
