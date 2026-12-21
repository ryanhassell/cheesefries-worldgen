package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.client.MapFramePolicy.RotationPace;
import org.realisticworldgen.client.MapFramePolicy.Source;

import static org.junit.jupiter.api.Assertions.*;

class MapRotationPaceTests {
    private final Object atlas=new Object();
    private final MapProjection.Surface surface=MapProjection.bounded(16384);

    private Source pose(boolean regional,double dx) {
        var camera=new MapCamera(surface);
        if(regional) camera.setMode(MapCamera.Mode.REGION,false);
        camera.drag(dx,0,336,1);
        return new Source(atlas,MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),4),0);
    }

    @Test void onlyCompatibleGlobeMotionGetsABoundedReleaseWindow() {
        var pace=new RotationPace();
        var shown=pose(false,0);
        var goal=pose(false,8);
        assertFalse(pace.active(goal,shown,false,1));
        assertFalse(pace.active(goal,null,true,1));
        assertFalse(pace.active(goal,goal,true,1));
        assertFalse(pace.active(goal,new Source(new Object(),shown.camera(),0),true,1));
        assertFalse(pace.active(goal,new Source(atlas,shown.camera(),1),true,1));
        assertFalse(pace.active(pose(true,8),pose(true,0),true,1));
        assertTrue(pace.active(goal,shown,true,10));
        assertTrue(pace.active(goal,shown,false,30_000_010));
        assertFalse(pose(false,4).usable(goal,shown,false));
        assertFalse(pace.active(goal,shown,false,50_000_010));
    }

    @Test void fastRotationsAreCappedAndExpensiveUploadsBackOffImmediately() {
        var pace=new RotationPace();
        assertEquals(50_000_000L,pace.period());
        for(int i=0;i<10;i++) pace.record(12_000_000L,500_000L);
        assertEquals(33_000_000L,pace.period());
        assertEquals(pace.period(),pace.uploadGap());
        pace.record(10_000_000L,4_000_000L);
        assertEquals(50_000_000L,pace.period());
        assertEquals(pace.period(),pace.uploadGap());
        pace.record(10_000_000L,500_000L);
        assertEquals(46_000_000L,pace.period());
    }

    @Test void slowRasterDoesNotHoldTheNextFastResultForAnotherFullInterval() {
        var pace=new RotationPace();
        for(int i=0;i<10;i++) pace.record(25_000_000L,500_000L);
        assertEquals(37_500_000L,pace.period());
        pace.record(90_000_000L,500_000L);
        assertEquals(50_000_000L,pace.period());
        assertEquals(33_000_000L,pace.uploadGap());
        assertEquals(1024,MapFramePolicy.resolution(672));
        assertEquals(66_666_667L,MapFramePolicy.interval(pose(true,0).camera()));
    }
}
