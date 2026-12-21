package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.client.MapFramePolicy.PendingPreview;
import org.realisticworldgen.client.MapFramePolicy.Source;

import static org.junit.jupiter.api.Assertions.*;

class MapDragReleaseTests {
    private static MapRaster.Camera pose(MapCamera camera) {
        return MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
    }

    @Test void slowDragReachesReleasedPositionBeforeTheExactRasterAcrossASeam() {
        var c = new MapCamera(MapProjection.wrapped(16384));
        c.setMode(MapCamera.Mode.REGION, false);
        c.zoomTo(1024, false);
        c.lookAt(-7880, 0, false);
        var current = pose(c);
        for (int i = 0; i < 10; i++) MapInteraction.drag(c, 9, 1, 336, 1);
        var job = pose(c);
        var pending = new PendingPreview();
        pending.begin(job);
        for (int i = 0; i < 4; i++) MapInteraction.drag(c, 9, 1, 336, 1);
        var goal = pose(c);
        assertTrue(job.centerX() < 0 && goal.centerX() > 0);
        assertNull(MapFramePolicy.preview(current, goal));
        assertFalse(pending.reachesRelease(job, goal, current));
        pending.release(goal, c.targetSpan());
        boolean release = pending.reachesRelease(job, goal, current);
        assertTrue(release);
        assertSame(goal, pending.handoff(job, goal));
        var atlas = new Object();
        var old = new Source(atlas, current, 1);
        var target = new Source(atlas, goal, 1);
        var result = new Source(atlas, job, 1);
        assertFalse(result.usable(target, old, false));
        assertTrue(result.usable(target, old, release));
        assertFalse(new Source(new Object(), job, 1).usable(target, old, release));
        assertFalse(new Source(atlas, job, 0).usable(target, old, release));
        assertTrue(target.usable(target, result, false));
    }

    @Test void allowOnlyTheSettledSpanAndCentreOfTheReleasedDrag() {
        var c = new MapCamera(MapProjection.bounded(16384));
        c.setMode(MapCamera.Mode.REGION, false);
        c.zoomTo(1024, false);
        var current = pose(c);
        c.lookAt(250, 0, false);
        var job = pose(c);
        var pending = new PendingPreview();
        pending.begin(job);
        c.zoomAt(.25, 1, .5, .5, true);
        MapInteraction.drag(c, -20, 0, 336, 1);
        var released = pose(c);
        pending.release(released, c.targetSpan());
        assertFalse(pending.reachesRelease(job, released, current));
        c.update(1, true);
        var goal = pose(c);
        assertTrue(pending.reachesRelease(job, goal, current));
        assertFalse(pending.reachesRelease(job, goal, released));
        MapInteraction.drag(c, -1, 0, 336, 1);
        assertFalse(pending.reachesRelease(job, pose(c), current));
        pending.begin(job);
        assertFalse(pending.reachesRelease(job, goal, current));
    }

    @Test void rejectPartialProgressAndChangedViewsAfterRelease() {
        var c = new MapCamera(MapProjection.bounded(16384));
        c.setMode(MapCamera.Mode.REGION, false);
        c.zoomTo(1024, false);
        var current = pose(c);
        c.lookAt(250, 0, false);
        var job = pose(c);
        var pending = new PendingPreview();
        pending.begin(job);
        c.lookAt(370, 0, false);
        pending.observe(pose(c));
        c.lookAt(500, 0, false);
        var goal = pose(c);
        pending.release(goal, c.targetSpan());
        assertFalse(pending.reachesRelease(job, goal, current));
        c.toggleView(false);
        assertFalse(pending.reachesRelease(job, pose(c), current));
    }
}
