package org.realisticworldgen.client;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.realisticworldgen.atlas.*;
import static org.junit.jupiter.api.Assertions.*;

class AtlasPageEdgeTests {
    private static final int N=216;

    private static AtlasSample ice(int x,int z) {
        return new AtlasSample(x,z,63,52,0,0,"minecraft:frozen_ocean",
                0,0,0,0,0,0,0,0,0,0,AtlasSample.WATER|AtlasSample.SNOW);
    }

    private static MapCamera region(int side,boolean wrapped,double x,double z,double span) {
        var camera=new MapCamera(wrapped?MapProjection.wrapped(side):MapProjection.bounded(side));
        camera.setMode(MapCamera.Mode.REGION,false);
        camera.lookAt(x,z,false);
        camera.zoomTo(span,false);
        return camera;
    }

    @Test void savedIceStaysOnThePageAtTheEndOfATrackpadZoom(@TempDir Path folder) throws Exception {
        int side=16384;
        var camera=region(side,false,15,-33.25,384);
        MapInteraction.zoomAt(camera,-4.4,1,.5,.5,true);
        for(int i=0;i<100;i++) camera.update(1./60,true);
        assertFalse(camera.moving());
        var window=MapSurveyWindow.forCamera(camera);
        assertEquals(0,window.level());
        assertEquals(15,camera.centerX());
        assertEquals(-33.25,camera.centerZ());
        // The camera covers [~ -490,520) x [~ -539,472). Exactly 64 cells on each axis.
        var shore=List.of(ice(32,0),ice(0,29),ice(-31,-34));
        try(var store=new AtlasStore(folder,side,s->fail(s))) {
            for(var sample:shore) store.record(sample);
        }
        try(var store=new AtlasStore(folder,side,s->fail(s))) {
            var cells=store.view(window.x(),window.z(),window.level(),false);
            assertEquals(3,cells.size(),"Both far banks and the opposite corner fit");
            var c=MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),0);
            var mask=AtlasInk.survey(N,c,new MapRaster.Scene(cells,List.of()));
            for(var sample:shore) {
                assertTrue(cells.stream().anyMatch(v->v.sample().equals(sample)));
                var at=WrappedMap.screen(N,c,sample.chunkX()*16+8,sample.chunkZ()*16+8);
                assertTrue(at[3]>0);
                assertNotEquals(0,mask[(int)at[1]*N+(int)at[0]]&AtlasInk.FROZEN);
            }
            assertNull(MapInteraction.sample(cells,side,0,511,7));
        }
    }

    @Test void mediumWheelZoomKeepsTheFarCellWithoutChangingResolution() {
        var camera=region(65536,false,254,254,384);
        for(int i=0;i<17;i++) MapInteraction.zoomAt(camera,-1,1,.5,.5,true);
        for(int i=0;i<120;i++) camera.update(1./60,true);
        var window=MapSurveyWindow.forCamera(camera);
        assertEquals(4,window.level());
        assertEquals(254,camera.centerX());
        assertEquals(254,camera.centerZ());
        int[] origin=AtlasStore.viewOrigin(4096,window.x(),window.z(),window.level());
        for(double edge:new double[]{254-camera.span()/2,254+camera.span()/2}) {
            int cell=(int)Math.floor((edge+32768)/256);
            for(int start:origin) assertTrue(cell>=start&&cell<start+64,"Dropped cell "+cell);
        }
    }

    @Test void halfChunksCannotPrintIceOntoTheOtherShoreOrABlankMargin() {
        int side=16400;
        for(boolean wrapped:new boolean[]{true,false}) for(int sign:new int[]{1,-1}) {
            int chunk=sign>0?512:-513;
            var sample=ice(chunk,chunk);
            var point=new AtlasStore.Cell(sample,1);
            var scene=new MapRaster.Scene(List.of(point),List.of());
            var mask=new AtlasShores.Mask(-1L,0xf0f0f0f0f0f0f0f0L);
            var local=Map.of(AtlasShores.key(sample),mask);
            var camera=region(side,wrapped,sign*8196,sign*8196,96);
            var c=MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),0);
            var ink=AtlasInk.survey(N,c,scene,local);
            int wet=0;
            for(int p=0;p<ink.length;p++) {
                var at=MapInteraction.pick(N,c,p%N+.5,p/N+.5);
                boolean known=at!=null&&MapInteraction.sample(scene.points(),side,0,at[0],at[1])!=null;
                if(known!=(ink[p]!=0)) fail("Wrong explored footprint at "+p+" wrapped="+wrapped+" side="+sign);
                if(known) {
                    wet++;
                    assertTrue(AtlasPress.wet(ink[p]));
                    assertEquals(sign<0,(ink[p]&AtlasInk.FROZEN)!=0,"Keep the original two-block sub-column index");
                }
            }
            assertEquals(18*18,wet);
        }
    }

    @Test void fullyGrantedRemainderStopsAtTheActualPeriod() {
        int side=16416;
        var camera=region(side,true,8204,10,3900);
        var window=MapSurveyWindow.forCamera(camera);
        assertEquals(2,window.level());
        // A fully granted final cell is only two chunks wide on this grid.
        var grant=new AtlasReveal();
        grant.add(new AtlasReveal.Region(511,-1,512,2));
        var cells=AtlasReveal.window(List.of(),grant,1026,2,window.x(),window.z(),true,AtlasPageEdgeTests::ice);
        assertEquals(1,cells.size());
        var c=MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),2);
        var ink=AtlasInk.survey(512,c,new MapRaster.Scene(cells,List.of()));
        assertNotEquals(0,ink[256*512+255]&AtlasInk.FROZEN);
        assertEquals(0,ink[256*512+257],"No grant on the opposite edge");
    }

    @Test void coarsePartialSurveyNeverWidensAtASeam() {
        var point=new AtlasStore.Cell(ice(512,0),1);
        var scene=new MapRaster.Scene(List.of(point),List.of());
        var c=MapRaster.Camera.of(region(16400,true,8196,8,384),63,MapRaster.Layer.RELIEF,MapStyle.defaults(),2);
        var mask=AtlasInk.survey(N,c,scene);
        assertNotEquals(0,mask[108*N+108]&AtlasInk.FROZEN);
        assertEquals(0,mask[108*N+112],"Unseen shore across the seam");
        assertEquals(0,mask[108*N+100],"Unseen child on the same side");
    }
}
