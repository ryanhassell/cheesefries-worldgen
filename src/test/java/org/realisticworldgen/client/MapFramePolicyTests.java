package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.client.MapFramePolicy.Source;

import static org.junit.jupiter.api.Assertions.*;

class MapFramePolicyTests {
    private final MapProjection.Surface surface=MapProjection.bounded(16384);
    private final Object atlas=new Object();

    private MapRaster.Camera camera(double x,double z,double span) {
        var c=new MapCamera(surface);
        c.setMode(MapCamera.Mode.REGION,false);
        c.zoomTo(span,false);
        c.lookAt(x,z,false);
        return MapRaster.Camera.of(c,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),0);
    }

    @Test void staleAtlasAndSupersededFramesNeverUpload() {
        var old=new Source(atlas,camera(0,0,1024),0);
        var mid=new Source(atlas,camera(30,0,1024),0);
        var next=new Source(atlas,camera(60,0,1024),0);
        assertTrue(mid.usable(next,old,true));
        assertFalse(mid.usable(next,old,false));
        assertFalse(old.usable(next,mid,true));
        assertFalse(mid.usable(mid,mid,true));
        assertFalse(mid.usable(new Source(new Object(),mid.camera(),0),old,true));
        assertFalse(mid.usable(new Source(atlas,mid.camera(),1),old,true));
        assertTrue(next.usable(next,mid,false));
    }

    @Test void panAndZoomUseTheSameProjectionForTextureLabelsAndPicking() {
        var bitmap=camera(-10,2,1024);
        for(int i=-10;i<=10;i++) {
            var goal=camera(4*i,-3*i,1024+i*18);
            var p=MapFramePolicy.preview(bitmap,goal);
            assertNotNull(p);
            var point=MapRaster.screen(1024,bitmap,148,-95,70);
            double px=p.x()*1024+point[0]*p.scale(),py=p.y()*1024+point[1]*p.scale();
            var hit=MapRaster.unproject(1024,goal,px,py);
            assertEquals(148,hit[0],1e-8);
            assertEquals(-95,hit[1],1e-8);
        }
        assertNull(MapFramePolicy.preview(bitmap,camera(8000,0,1024)));
        assertNull(MapFramePolicy.preview(bitmap,camera(0,0,64)));
        var globe=MapRaster.Camera.of(new MapCamera(surface),63,MapRaster.Layer.RELIEF,MapStyle.defaults(),0);
        assertNull(MapFramePolicy.preview(globe,globe));
        assertNull(MapFramePolicy.preview(bitmap,globe));
    }

    @Test void conversionPreservesColorAndAlpha() {
        int[] argb={0,0xff123456,0x7f123456,0x10abcdef,-1};
        assertArrayEquals(new int[]{0,0xff563412,0x7f563412,0x10efcdab,-1},MapFramePolicy.nativePixels(argb));
    }
}
