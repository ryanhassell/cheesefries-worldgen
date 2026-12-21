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

    private static MapRaster.Camera pose(MapCamera c) {
        return MapRaster.Camera.of(c,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),0);
    }

    @Test void zoomAcrossWrappedEdgesKeepsThePreviewAndWeatherAtThePointer() {
        for(int sx=-1;sx<=1;sx++) for(int sz=-1;sz<=1;sz++) {
            if(sx==0&&sz==0) continue;
            var c=new MapCamera(MapProjection.wrapped(16384));
            c.setMode(MapCamera.Mode.REGION,false);
            c.lookAt(sx*8184,sz*8184,false);
            c.zoomTo(512,false);
            var bitmap=pose(c);
            double fx=.5+sx*.25,fy=.5+sz*.25;
            var anchor=WrappedMap.pick(512,bitmap,fx*512,fy*512);
            c.zoomAt(1,1,fx,fy,true);
            for(int i=0;i<8;i++) {
                c.update(1./60,true);
                var goal=pose(c);
                var p=MapFramePolicy.preview(bitmap,goal);
                assertNotNull(p);
                double x=p.x()+fx*p.scale(),y=p.y()+fy*p.scale();
                assertEquals(fx,x,1e-9);
                assertEquals(fy,y,1e-9);
                assertArrayEquals(anchor,WrappedMap.pick(512,goal,x*512,y*512),1e-7);
                double u=PlanetAtmosphereLayer.start(goal,goal.centerX()-bitmap.centerX(),512);
                double v=PlanetAtmosphereLayer.start(goal,goal.centerZ()-bitmap.centerZ(),512);
                assertEquals(fx,u+x*goal.span()/512,1e-9);
                assertEquals(fy,v+y*goal.span()/512,1e-9);
            }
        }
        assertNull(MapFramePolicy.preview(camera(8184,0,512),camera(-8184,0,512)));
    }

    @Test void wrappedReversalRejectsAFrameFartherFromTheTarget() {
        var c=new MapCamera(MapProjection.wrapped(16384));
        c.setMode(MapCamera.Mode.REGION,false);
        c.zoomTo(512,false);
        c.lookAt(8160,-8160,false);
        var far=new Source(atlas,pose(c),0);
        c.lookAt(-8184,8184,false);
        var near=new Source(atlas,pose(c),0);
        c.lookAt(8188,-8188,false);
        var goal=new Source(atlas,pose(c),0);
        assertTrue(near.usable(goal,far,true));
        assertFalse(far.usable(goal,near,true));
        assertFalse(near.usable(goal,far,false));
        c.lookAt(0,0,false);
        assertNull(MapFramePolicy.preview(goal.camera(),pose(c)));
    }

    @Test void conversionPreservesColorAndAlpha() {
        int[] argb={0,0xff123456,0x7f123456,0x10abcdef,-1};
        assertArrayEquals(new int[]{0,0xff563412,0x7f563412,0x10efcdab,-1},MapFramePolicy.nativePixels(argb));
    }
}
