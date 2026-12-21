package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class WrappedMapTests {
    private static MapRaster.Camera at(boolean regional,boolean wrap,double x,double z,int span,int level) {
        return new MapRaster.Camera(regional,0,0,1,x,z,span,16384,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),level,
                wrap?MapProjection.wrapped(16384):MapProjection.bounded(16384));
    }

    private static AtlasStore.Cell sample(int x,int z,long explored) {
        return new AtlasStore.Cell(new AtlasSample(Math.floorDiv(x,16),Math.floorDiv(z,16),74,74,0xff158000,0xff198900,
                "minecraft:plains",.7f,.6f,0,0,0,0,0,0,0,0,0),explored);
    }

    @Test void acrossEachSeamTerrainPlayerMarkersAndCursorAgree() {
        for (int sign:new int[]{-1,1}) for (int axes=1;axes<=3;axes++) {
            int cx=(axes&1)==0?8:sign*8180, cz=(axes&2)==0?8:sign*8180;
            int x=(axes&1)==0?8:-cx, z=(axes&2)==0?8:-cz;
            var c=at(true,true,cx,cz,256,0);
            int px=128+((axes&1)==0?0:sign*24), pz=128+((axes&2)==0?0:sign*24);
            var player=WrappedMap.screen(256,c,x,z);
            assertEquals(1,player[3]);
            assertEquals(px,player[0]);
            assertEquals(pz,player[1]);
            assertArrayEquals(new double[]{x,z},WrappedMap.pick(256,c,px,pz));
            var cell=sample(x,z,1);
            var scene=new MapRaster.Scene(List.of(cell),List.of());
            int[] terrain=WrappedMap.render(256,c,scene);
            int[] bare=MapRaster.render(256,c,scene);
            int center=256*pz+px;
            assertNotEquals(bare[center],terrain[center]);
            assertEquals(MapRaster.render(256,at(true,true,x,z,256,0),scene)[128*256+128],terrain[center]);
            assertEquals(bare[128*256+128],terrain[128*256+128]);
            for(var shape:List.of(MapRaster.Marker.Shape.WAYPOINT,MapRaster.Marker.Shape.OTHER,MapRaster.Marker.Shape.SPAWN)) {
                var pin=new MapRaster.Marker(x,z,0xffff00ff,shape,0);
                var marked=WrappedMap.render(256,c,new MapRaster.Scene(List.of(cell),List.of(pin)));
                boolean found=false;
                for(int row=pz-16;row<=pz+8;row++) for(int col=px-8;col<=px+8;col++)
                    found|=marked[row*256+col]!=terrain[row*256+col];
                assertTrue(found,shape.toString());
            }
        }
    }

    @Test void tieAndWaypointsUseTheCanonicalHalfOpenInterval() {
        var c=at(true,true,8180,-8180,256,0);
        assertArrayEquals(new double[]{-8192,-8192},WrappedMap.pick(256,c,140,116));
        assertEquals(-8192,WrappedMap.offset(c,24576));
        assertEquals(-8192,WrappedMap.offset(c,-24576));
        var pins=List.of(new Waypoints.Waypoint("a","test:map",-8191,0,-1),
                new Waypoints.Waypoint("b","else:map",8191,0,-1));
        // The same pointer (8191,0) can reach the opposite edge only when the map draws it there.
        assertEquals(0,WrappedMap.nearestAt(pins,"test:map",at(true,true,8180,0,256,0),256,139,128));
        assertEquals(-1,WrappedMap.nearestAt(pins,"test:map",at(true,false,8180,0,256,0),256,139,128));
    }

    @Test void partialSurveyNeverPaintsUnexploredNeighbors() {
        var c=at(true,true,8180,8,256,2);
        var partial=new MapRaster.Scene(List.of(sample(-8180,8,1)),List.of());
        var full=new MapRaster.Scene(List.of(sample(-8180,8,16)),List.of());
        var blank=new MapRaster.Scene(List.of(),List.of());
        int probe=128*256+176;
        assertEquals(WrappedMap.render(256,c,blank)[probe],WrappedMap.render(256,c,partial)[probe]);
        assertNotEquals(WrappedMap.render(256,c,blank)[probe],WrappedMap.render(256,c,full)[probe]);
    }

    @Test void fullSurveyStaysInsideOneRasterBudgetOnEveryPreset() {
        for (int side:new int[]{16384,65536,262144,1048576}) {
            int width=side/64, group=width/16;
            var c=new MapRaster.Camera(true,0,0,1,side/2-3,-side/2+3,side,side,63,
                    MapRaster.Layer.RELIEF,MapStyle.defaults(),Integer.numberOfTrailingZeros(group),MapProjection.wrapped(side));
            var points=new java.util.ArrayList<AtlasStore.Cell>();
            for(int x=-32;x<32;x++) for(int z=-32;z<32;z++)
                points.add(sample(x*width+width-1,z*width,(long)group*group));
            var copies=WrappedMap.visibleCells(c,points);
            assertEquals(65*65,copies.size());
            assertTrue(copies.size()<=MapRaster.PLANET_POINTS);
            assertEquals(AtlasStore.MAX_POINTS,points.size());
            assertEquals(128*128,WrappedMap.render(128,c,new MapRaster.Scene(points,List.of())).length);
        }
    }

    @Test void irregularCustomSideClipsBothDirectionsWithoutShiftingGridOrigin() {
        int side=16400;
        for(int sign:new int[]{-1,1}) for(int axes=1;axes<=3;axes++) {
            int x=(axes&1)==0?8:-sign*8188, z=(axes&2)==0?8:-sign*8188;
            var c=new MapRaster.Camera(true,0,0,1,(axes&1)==0?8:-x,(axes&2)==0?8:-z,256,side,63,
                    MapRaster.Layer.RELIEF,MapStyle.defaults(),0,MapProjection.wrapped(side));
            int px=128+((axes&1)==0?0:sign*24), pz=128+((axes&2)==0?0:sign*24);
            var scene=new MapRaster.Scene(List.of(sample(x,z,1)),List.of());
            assertNotEquals(MapRaster.render(256,c,scene)[pz*256+px],WrappedMap.render(256,c,scene)[pz*256+px]);
            assertArrayEquals(new double[]{x,z},WrappedMap.pick(256,c,px,pz));
        }
    }

    @Test void boundedAndGlobeUseUnmodifiedProjectionAndRaster() {
        var scene=new MapRaster.Scene(List.of(sample(-8180,0,1)),List.of());
        for (var c:List.of(at(true,false,8180,0,256,0),at(false,true,8180,0,256,0))) {
            assertArrayEquals(MapRaster.render(256,c,scene),WrappedMap.render(256,c,scene));
            assertArrayEquals(MapRaster.unproject(256,c,152,128),WrappedMap.pick(256,c,152,128));
            assertArrayEquals(MapRaster.screen(256,c,-8180,0,71),WrappedMap.screen(256,c,-8180,0));
        }
    }

    @Test void flatDeleteCannotReachAcrossTheTextureOrBeyondTheViewport() {
        var flat=at(true,true,0,0,16384,0);
        for(int sign:new int[]{-1,1}) for(int axes=1;axes<=3;axes++) {
            int x=(axes&1)!=0?sign*8128:0,z=(axes&2)!=0?sign*8128:0;
            var pins=List.of(new Waypoints.Waypoint("camp","test:map",x,z,-1));
            var shown=WrappedMap.screen(512,flat,x,z);
            assertEquals(0,WrappedMap.nearestAt(pins,"test:map",flat,512,shown[0],shown[1]));
            assertEquals(-1,WrappedMap.nearestAt(pins,"test:map",flat,512,512-shown[0],512-shown[1]));
        }
        var outside=List.of(new Waypoints.Waypoint("camp","test:map",540,0,-1));
        assertEquals(-1,WrappedMap.nearestAt(outside,"test:map",at(true,true,0,0,1024,0),512,511,256));
    }

    @Test void oldFlatPinAndItsCanonicalCopyDrawOnTheSameGlobeFace() {
        for(int sign:new int[]{-1,1}) {
            int raw=sign*8256,folded=-sign*8128;
            var camera=new MapCamera(MapProjection.wrapped(16384));
            camera.lookAt(folded,folded,false);
            var globe=MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),0);
            var anchor=WrappedMap.screen(256,globe,folded,folded);
            assertEquals(1,anchor[3]);
            assertArrayEquals(anchor,WrappedMap.screen(256,globe,raw,raw),1e-8);
            var legacy=List.of(new Waypoints.Waypoint("camp","test:map",raw,raw,-1));
            assertEquals(0,WrappedMap.nearestAt(legacy,"test:map",globe,256,anchor[0],anchor[1]));
            for(var shape:List.of(MapRaster.Marker.Shape.WAYPOINT,MapRaster.Marker.Shape.SPAWN,MapRaster.Marker.Shape.OTHER)) {
                var old=new MapRaster.Marker(raw,raw,0xffee9988,shape,0);
                var local=new MapRaster.Marker(folded,folded,0xffee9988,shape,0);
                assertArrayEquals(WrappedMap.render(256,globe,new MapRaster.Scene(List.of(),List.of(local))),
                        WrappedMap.render(256,globe,new MapRaster.Scene(List.of(),List.of(old))));
            }
        }
    }

    @Test void centreAndCursorAtTheSouthPoleStayOnTheVisibleFace() {
        var camera=new MapCamera(MapProjection.wrapped(16384));
        for(int face:new int[]{2,3}) {
            camera.selectFace(face,false);
            var globe=MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),0);
            var point=WrappedMap.pick(256,globe,128,128);
            var center=MapInteraction.center(globe,camera);
            assertEquals(face==2?-8192:8191,center.z());
            assertEquals(center.z(),Math.floor(point[1]));
            assertEquals(center,MapInteraction.center(null,camera));
            assertEquals(1,WrappedMap.screen(256,globe,center.x(),center.z())[3]);
        }
    }
}
