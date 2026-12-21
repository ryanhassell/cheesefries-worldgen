package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.MapStyle;

import static org.junit.jupiter.api.Assertions.*;

class GlobeSpinTests {
    private static final int SIDE=16384, SIZE=400;
    private static final long MS=1_000_000L;
    private static final double EPS=1e-9;

    private static MapCamera globe() {
        return new MapCamera(MapProjection.wrapped(SIDE));
    }

    private static GlobeSpin flick(MapCamera camera) {
        var spin=new GlobeSpin();
        spin.grab(camera,null,0);
        spin.drag(camera,60,0,SIZE,1,100*MS);
        spin.release(100*MS,true);
        assertTrue(spin.spinning());
        return spin;
    }

    @Test void directDragThenAWeightedGlideForAboutASecondAndAHalf() {
        var camera=globe();
        var spin=flick(camera);
        double direct=60/(SIZE*MapCamera.GLOBE_SCALE);
        assertEquals(direct,camera.yaw(),EPS);
        double step=Double.POSITIVE_INFINITY;
        for(int i=1;i<=20;i++) {
            double prior=camera.yaw();
            spin.advance(camera,(100+i*100L)*MS,true);
            double distance=camera.yaw()-prior;
            assertTrue(distance>=0&&distance<=step);
            if(i<=10) assertTrue(spin.spinning());
            step=distance;
        }
        assertFalse(spin.spinning());
        assertTrue(camera.yaw()>direct+1&&camera.yaw()<direct+1.6);
        assertFalse(camera.moving());
    }

    @Test void matchingGesturesIgnoreGuiScaleMousePollingAndFrameRate() {
        double reference=Double.NaN;
        for(int size:new int[]{200,400,800}) for(int count:new int[]{1,5,40})
            for(int frameMs:new int[]{5,17,50,100}) {
                var camera=globe();
                var spin=new GlobeSpin();
                spin.grab(camera,null,0);
                for(int i=1;i<=count;i++) spin.drag(camera,.12*size/count,0,size,1,120*MS*i/count);
                spin.release(120*MS,true);
                for(int t=frameMs;t<=2200;t+=frameMs) spin.advance(camera,(120+t)*MS,true);
                assertFalse(spin.spinning());
                if(Double.isNaN(reference)) reference=camera.yaw();
                assertEquals(reference,camera.yaw(),EPS);
            }
    }

    @Test void grabbingStopsTheVisiblePoseAndCancelsTheOldThrow() {
        var camera=globe();
        var spin=flick(camera);
        var shown=MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),4);
        spin.advance(camera,140*MS,true);
        assertTrue(camera.yaw()>shown.yaw());
        spin.grab(camera,shown,150*MS);
        assertTrue(spin.held());
        spin.advance(camera,180*MS,true);
        assertEquals(shown.yaw(),camera.yaw(),EPS);
        spin.release(180*MS,true);
        assertFalse(spin.spinning());
        spin.grab(camera,shown,200*MS);
        spin.drag(camera,-35,0,SIZE,1,240*MS);
        spin.release(240*MS,true);
        double prior=camera.yaw();
        spin.advance(camera,260*MS,true);
        assertTrue(camera.yaw()<prior);
    }

    @Test void slowPlacementPauseAndReducedMotionDoNotFling() {
        for(int mode=0;mode<3;mode++) {
            var camera=globe();
            var spin=new GlobeSpin();
            spin.grab(camera,null,0);
            spin.drag(camera,mode==0?5:65,0,SIZE,1,200*MS);
            double end=camera.yaw();
            spin.release((mode==1?340:200)*MS,mode!=2);
            assertFalse(spin.spinning());
            spin.advance(camera,360*MS,true);
            assertEquals(end,camera.yaw());
        }
    }

    @Test void aStallCancellationOrModeChangeCannotRestartMotion() {
        for(int mode=0;mode<4;mode++) {
            var camera=globe();
            var spin=flick(camera);
            if(mode==0) spin.cancel();
            if(mode==1) camera.setMode(MapCamera.Mode.REGION,false);
            double x=camera.centerX(),z=camera.centerZ(),yaw=camera.yaw();
            spin.advance(camera,(mode==2?500:130)*MS,mode!=3);
            assertFalse(spin.spinning());
            spin.advance(camera,550*MS,true);
            assertEquals(x,camera.centerX());
            assertEquals(z,camera.centerZ());
            assertEquals(yaw,camera.yaw());
        }
    }

    @Test void coalescedMotionAndPitchWrapCannotReverseOrExplode() {
        var camera=globe();
        MapInteraction.turn(camera,0,Math.PI-.05);
        double yaw=camera.yaw();
        var spin=new GlobeSpin();
        spin.grab(camera,null,0);
        spin.drag(camera,30,30,SIZE,1,0);
        spin.release(0,true);
        double pitch=camera.pitch(),dragged=camera.yaw();
        assertTrue(pitch<0&&dragged<yaw);
        spin.advance(camera,10*MS,true);
        assertTrue(camera.pitch()>pitch&&camera.yaw()<dragged);
        assertTrue(Math.hypot(camera.pitch()-pitch,camera.yaw()-dragged)<.056);
    }

    @Test void aLargeVerticalFlickRetainsItsSignBeyondHalfATurn() {
        var camera=globe();
        var spin=new GlobeSpin();
        spin.grab(camera,null,0);
        spin.drag(camera,0,150,SIZE,3,80*MS);
        spin.release(80*MS,true);
        double pitch=camera.pitch();
        assertTrue(pitch<0);
        spin.advance(camera,100*MS,true);
        assertTrue(camera.pitch()>pitch);
    }

    @Test void panAndZoomStillWorkAcrossTheMeridian() {
        var camera=globe();
        camera.lookAt(-SIDE/2+16,0,false);
        camera.zoomTo(camera.span()/2,false);
        double before=camera.yaw();
        var spin=flick(camera);
        assertEquals(60/(SIZE*MapCamera.GLOBE_SCALE*2),camera.yaw()-before,EPS);
        assertTrue(camera.centerX()>0);
        spin.advance(camera,160*MS,true);
        assertTrue(camera.centerX()>0&&camera.centerX()<SIDE/2);
        camera.setMode(MapCamera.Mode.REGION,false);
        spin.grab(camera,null,170*MS);
        assertFalse(spin.held());
        assertFalse(spin.spinning());
    }
}
