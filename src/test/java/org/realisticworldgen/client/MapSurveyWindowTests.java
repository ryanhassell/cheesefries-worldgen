package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.fabric.AtlasPackets;
import java.util.List;
import java.util.concurrent.ForkJoinPool;
import static org.junit.jupiter.api.Assertions.*;

class MapSurveyWindowTests {
    private static MapCamera map(int side,double x,double z,double span) {
        var camera=new MapCamera(MapProjection.wrapped(side));
        camera.setMode(MapCamera.Mode.REGION,false);
        camera.lookAt(x,z,false);
        camera.zoomTo(span,false);
        return camera;
    }

    @Test void fullWidthPanFitsWithoutChangingCameraOrAlternatingLevels() {
        for(int side:new int[]{16384,16416,16400,65536}) for(int level=0;level<=3;level++) {
            int width=16<<level;
            for(double cells:new double[]{60.99,61,62,62.9,63,63.01,64}) {
                int first=-1;
                for(int i=-18;i<=18;i++) {
                    var camera=map(side,side*.5+i*width/16.0,3.125+i*width/16.0,width*cells);
                    double x=camera.centerX(),z=camera.centerZ();
                    var request=MapSurveyWindow.forCamera(camera);
                    if(first==-1) first=request.level();
                    assertEquals(first,request.level());
                    assertEquals(x,camera.centerX());
                    assertEquals(z,camera.centerZ());
                    assertEquals(width*cells,camera.span());
                    int chunks=((side+31)/32)*2;
                    int[] origin=AtlasStore.viewOrigin(chunks,request.x(),request.z(),request.level(),true);
                    int n=(chunks+(1<<request.level())-1)>>request.level();
                    for(int j=0;j<=128;j++) {
                        double offset=(j/128.0-.5)*(camera.span()-1e-5);
                        for(int axis=0;axis<2;axis++) {
                            double block=(axis==0?x:z)+offset;
                            block-=side*Math.floor((block+side*.5)/side);
                            int index=((int)Math.floor(block/16)+chunks/2)>>request.level();
                            assertTrue(Math.floorMod(index-origin[axis],n)<64);
                        }
                    }
                }
                if(side==16384&&cells<=63) assertEquals(level,first);
            }
        }
    }

    @Test void exactWidthCornerBothRendersAndPicksTheOuterStrip() {
        var camera=map(16384,8256,8256,8192);
        var request=MapSurveyWindow.forCamera(camera);
        try(var pool=new ForkJoinPool(1)) {
            var points=pool.submit(()->AtlasReveal.window(List.of(),AtlasReveal.everything(),1024,request.level(),
                    request.x(),request.z(),true,(x,z)->new AtlasSample(x,z,74,74,0xff158000,0xff198900,
                            "minecraft:plains",.7f,.6f,0,0,0,0,0,0,0,0,0))).join();
            assertTrue(points.size()<=AtlasStore.MAX_POINTS);
            var c=MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),request.level());
            int[] painted=WrappedMap.render(256,c,new MapRaster.Scene(points,List.of()));
            int[] bare=WrappedMap.render(256,c,new MapRaster.Scene(List.of(),List.of()));
            for(int x:new int[]{0,255}) for(int z:new int[]{0,255}) {
                var p=WrappedMap.pick(256,c,x+.5,z+.5);
                assertNotNull(MapInteraction.sample(points,16384,c.level(),p[0],p[1]));
                assertNotEquals(bare[z*256+x],painted[z*256+x]);
            }
        }
    }

    @Test void widerSurveyDoesNotGrantUnseenChunksBesideAPartialSample() {
        var w=MapSurveyWindow.forCamera(map(16384,8184,8184,1024));
        var grant=new AtlasReveal();
        grant.add(new AtlasReveal.Region(-512,-512,-512,-512));
        var cells=AtlasReveal.window(List.of(),grant,1024,w.level(),w.x(),w.z(),true,
                (x,z)->new AtlasSample(x,z,74,74,0xff158000,0xff198900,"minecraft:plains",.7f,.6f,0,0,0,0,0,0,0,0,0));
        assertEquals(1,cells.size());
        assertNotNull(MapInteraction.sample(cells,16384,w.level(),-8191,-8191));
        assertNull(MapInteraction.sample(cells,16384,w.level(),-8175,-8191));
    }

    private static AtlasPackets.View view(int level,boolean debug,boolean shared,boolean last,String dimension) {
        return new AtlasPackets.View(7,dimension,16384,1,63,level,debug,shared,0,0,0,0,0,false,List.of(),0,last,List.of());
    }

    @Test void wideningViewUsesOnlyCompleteMatchingSurveys() {
        var camera=map(16384,8100,8100,1536);
        var window=MapSurveyWindow.forCamera(camera);
        var shown=view(0,false,false,true,"a");
        var wider=view(1,false,false,true,"a");
        assertTrue(window.expanding(camera,shown));
        assertFalse(window.expanding(camera,wider));
        assertTrue(window.matches(wider,shown));
        assertFalse(window.matches(null,shown));
        assertFalse(window.matches(shown,shown));
        assertFalse(window.matches(view(1,true,false,true,"a"),shown));
        assertFalse(window.matches(view(1,false,true,true,"a"),shown));
        assertFalse(window.matches(view(1,false,false,false,"a"),shown));
        assertFalse(window.matches(view(1,false,false,true,"b"),shown));
    }

    @Test void wholePlanetAndBoundedRequestsKeepTheirOriginalResolution() {
        var camera=new MapCamera(MapProjection.bounded(16384));
        camera.setMode(MapCamera.Mode.REGION,false);
        camera.lookAt(-10.9,12.25,false);
        camera.zoomTo(1024,false);
        assertEquals(new MapSurveyWindow(0,-10,12),MapSurveyWindow.forCamera(camera));
        assertEquals(new MapSurveyWindow(4,0,0),MapSurveyWindow.forCamera(map(16384,718,935,16384)));
        var globe=new MapCamera(MapProjection.wrapped(16384));
        assertEquals(new MapSurveyWindow(4,0,0),MapSurveyWindow.forCamera(globe));
    }

    @Test void pointerZoomKeepsAFullTransferAliveAcrossCellBoundaries() {
        for(boolean wrapped:new boolean[]{false,true}) for(boolean animate:new boolean[]{false,true}) {
            var c=new MapCamera(wrapped?MapProjection.wrapped(16384):MapProjection.bounded(16384));
            c.setMode(MapCamera.Mode.REGION,false);
            c.lookAt(wrapped?8160:0,0,false);
            c.zoomTo(512,false);
            var sent=MapSurveyWindow.forCamera(c);
            boolean crossed=false;
            for(int tick=1;tick<=88;tick++) {
                if(tick%11==0) c.zoomAt(tick<=44?1:-1,1,.84,.26,animate);
                for(int i=0;i<3;i++) c.update(1./60,animate);
                var exact=MapSurveyWindow.forCamera(c);
                crossed|=Math.floorDiv(exact.x(),16)!=Math.floorDiv(sent.x(),16);
                assertEquals(sent,exact.retain(c,sent));
            }
            assertTrue(crossed);
        }
    }

    @Test void sendsAgainForEdgeMovementNewDetailAndCustomPeriods() {
        var c=map(16384,0,0,512);
        var sent=MapSurveyWindow.forCamera(c);
        c.lookAt(192,-192,false);
        var near=MapSurveyWindow.forCamera(c);
        assertSame(near,near.retain(c,null));
        assertSame(sent,near.retain(c,sent));
        c.lookAt(192,-192.01,false);
        var far=MapSurveyWindow.forCamera(c);
        assertSame(far,far.retain(c,sent));
        c.lookAt(0,0,false);
        c.zoomTo(1200,false);
        var coarse=MapSurveyWindow.forCamera(c);
        assertNotEquals(sent.level(),coarse.level());
        assertSame(coarse,coarse.retain(c,sent));
        c.zoomTo(512,false);
        assertSame(sent,sent.retain(c,coarse));
        var custom=map(16400,32,0,512);
        var next=MapSurveyWindow.forCamera(custom);
        assertSame(next,next.retain(custom,sent));
    }

    @Test void retainedSurveyMatchesRecentredPixelsAtTheWrappedCorner() {
        var c=map(16384,8160,-8160,544);
        var sent=MapSurveyWindow.forCamera(c);
        c.lookAt(8336,-8336,false);
        var exact=MapSurveyWindow.forCamera(c);
        assertNotEquals(sent,exact);
        assertEquals(sent,exact.retain(c,sent));
        var pose=MapRaster.Camera.of(c,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),0);
        var grant=new AtlasReveal();
        grant.add(new AtlasReveal.Region(-512,490,-493,511));
        AtlasReveal.Samples sample=(x,z)->new AtlasSample(x,z,70+Math.floorMod(x+z,24),64,
                0xff408533,0xff339911,"minecraft:plains",.3f,.6f,0,0,0,0,0,0,0,0,0);
        try(var pool=new ForkJoinPool(1)) {
            var a=pool.submit(()->AtlasReveal.window(List.of(),grant,1024,0,sent.x(),sent.z(),true,sample)).join();
            var b=pool.submit(()->AtlasReveal.window(List.of(),grant,1024,0,exact.x(),exact.z(),true,sample)).join();
            assertFalse(a.isEmpty());
            assertArrayEquals(WrappedMap.render(256,pose,new MapRaster.Scene(a,List.of())),
                    WrappedMap.render(256,pose,new MapRaster.Scene(b,List.of())));
        }
    }
}
