package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import static org.junit.jupiter.api.Assertions.*;

class GlobeGrabTests {
    private static final int SIDE=16384,SIZE=256;
    private static final double FRAME=1./60,EPS=1e-10;

    private static MapRaster.Camera pose(MapCamera c) {
        return MapRaster.Camera.of(c,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),4);
    }

    @Test void grabStopsAnEasedFaceChangeOnTheDisplayedFrame() {
        var camera=new MapCamera(MapProjection.wrapped(SIDE));
        camera.selectFace(4,false); // Origin and Edge share a zoom.
        var shown=pose(camera);
        camera.selectFace(5,true);
        camera.update(FRAME,true);
        var pending=pose(camera);
        assertTrue(camera.moving());
        assertNull(MapFramePolicy.preview(shown,pending));
        assertTrue(Math.abs(pending.yaw()-shown.yaw())>.5);

        var spin=new GlobeSpin();
        spin.grab(camera,shown,16_666_667L);
        camera.update(FRAME,true);
        var held=pose(camera);
        var atlas=new Object();
        var old=new MapFramePolicy.Source(atlas,shown,1);
        var work=new MapFramePolicy.Source(atlas,pending,1);
        var wanted=new MapFramePolicy.Source(atlas,held,1);
        assertFalse(work.usable(wanted,old,spin.held()),"late face frame would move a stationary grab");
        assertEquals(shown,held);
        spin.release(50_000_000L,true);
        assertFalse(spin.spinning());
    }

    @Test void horizontalDragUsesTheVisibleSideOfBothPoles() {
        for(int sign:new int[]{-1,1}) {
            var camera=new MapCamera(MapProjection.bounded(SIDE));
            MapInteraction.turn(camera,0,sign*Math.toRadians(89));
            var shown=pose(camera);
            var point=MapInteraction.pick(SIZE,shown,128,128+sign*25);
            assertNotNull(point);
            camera.nudge(0,-sign,1,true);
            camera.update(FRAME,true);
            assertTrue(sign*camera.pitch()>Math.PI/2);
            var spin=new GlobeSpin();
            spin.grab(camera,shown,16_666_667L);
            spin.drag(camera,16,0,SIZE,1,33_333_334L);
            var marker=WrappedMap.screen(SIZE,pose(camera),point[0],point[1]);
            assertTrue(marker[3]>0);
            assertTrue(marker[0]>128,"a right drag should move the displayed ground right");
            assertEquals(shown.pitch(),camera.pitch(),EPS);
        }
    }

    @Test void catchPreservesWheelZoomAndIgnoresOtherSurfacesOrCompletedTurns() {
        var camera=new MapCamera(MapProjection.wrapped(SIDE));
        var spin=new GlobeSpin();
        var shown=pose(camera);
        camera.nudge(1,0,1,true);
        camera.zoomAt(1,1,.5,.5,true);
        camera.update(FRAME,true);
        double span=camera.span(),goal=camera.targetSpan();
        spin.grab(camera,shown,10);
        assertEquals(shown.yaw(),camera.yaw(),EPS);
        assertEquals(span,camera.span());
        assertEquals(goal,camera.targetSpan());
        assertNotEquals(span,goal);
        camera.update(1,true);
        assertEquals(goal,camera.span());

        camera.nudge(1,0,1,false);
        double completed=camera.yaw();
        spin.grab(camera,shown,20);
        assertEquals(completed,camera.yaw(),EPS);
        camera.nudge(1,0,1,true);
        camera.update(FRAME,true);
        double active=camera.yaw();
        spin.grab(camera,pose(new MapCamera(MapProjection.bounded(SIDE))),30);
        assertEquals(active,camera.yaw(),EPS);
    }
}
