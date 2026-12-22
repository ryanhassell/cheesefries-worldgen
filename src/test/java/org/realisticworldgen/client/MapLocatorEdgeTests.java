package org.realisticworldgen.client;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import static org.junit.jupiter.api.Assertions.*;

class MapLocatorEdgeTests {
    private static final int SIZE=256;
    private static final List<MapRaster.Marker.Shape> LOCATORS=List.of(MapRaster.Marker.Shape.WAYPOINT,
            MapRaster.Marker.Shape.SPAWN,MapRaster.Marker.Shape.OTHER);

    private static MapRaster.Camera camera(boolean flat,boolean wrap,double zoom) {
        return new MapRaster.Camera(flat,0,0,zoom,flat&&wrap?8180:0,0,flat?256:16384,16384,63,
                MapRaster.Layer.RELIEF,MapStyle.defaults(),4,wrap?MapProjection.wrapped(16384):MapProjection.bounded(16384));
    }

    private static MapRaster.Marker mark(MapRaster.Marker.Shape shape,int x,int z) {
        return new MapRaster.Marker(x,z,0xffff0088,shape,0);
    }

    private static int[] render(MapRaster.Camera c,MapRaster.Marker... markers) {
        return WrappedMap.render(SIZE,c,new MapRaster.Scene(List.of(),List.of(markers)));
    }

    @Test void northEdgeWaypointIsVisibleWhereItCanBeSelected() {
        for(boolean wrap:new boolean[]{true,false}) {
            int x=wrap?-8188:24;
            var c=camera(true,wrap,1);
            var pins=List.of(new Waypoints.Waypoint("Camp","test:map",x,-128,-1));
            assertEquals(0,WrappedMap.nearestAt(pins,"test:map",c,SIZE,152,0));
            for(var kind:LOCATORS)
                assertFalse(Arrays.equals(render(c),render(c,mark(kind,x,-128))),kind.toString());
        }
    }

    @Test void anchorsOutsideTheFlatMapOrZoomedGlobeLeaveNoFragments() {
        var flat=camera(true,false,1);
        var globe=camera(false,true,2.2);
        // At the equator the face ends at 2048. The raised locator plane (1.006)
        // puts 1714 just past the texture edge, while 1700 clears it by one pixel.
        for(int sign:new int[]{-1,1}) {
            assertEquals(0,WrappedMap.screen(SIZE,globe,sign*1714,0)[3]);
            assertEquals(1,WrappedMap.screen(SIZE,globe,sign*1700,0)[3]);
        }
        for(var kind:LOCATORS) {
            assertArrayEquals(render(flat),render(flat,mark(kind,0,129),mark(kind,-129,0),mark(kind,129,0)));
            assertArrayEquals(render(globe),render(globe,mark(kind,1714,0),mark(kind,-1714,0)));
            assertFalse(Arrays.equals(render(globe),render(globe,mark(kind,1700,0))));
        }
    }

    @Test void adjacentHiddenFacesCannotLeakIconsOutsideTheSilhouette() {
        var c=camera(false,false,1);
        for(var kind:LOCATORS)
            assertArrayEquals(render(c),render(c,mark(kind,2060,0),mark(kind,-2060,0)));
    }

    @Test void plateauMarkersKeepTheLowlandFootprintAboveRelief() {
        var c=camera(false,true,1);
        var high=new ArrayList<AtlasStore.Cell>();
        for(int x=-4;x<4;x++) for(int z=-4;z<4;z++)
            high.add(new AtlasStore.Cell(new AtlasSample(x*16,z*16,315,315,0xff116622,0xff115511,
                    "minecraft:plains",.5f,.2f,0,0,0,0,0,0,0,0,0),256));
        for(var kind:LOCATORS) {
            var m=mark(kind,0,0);
            int[] bare=render(c), low=MapRaster.render(SIZE,c,new MapRaster.Scene(List.of(),List.of(m)));
            int[] expected=MapRaster.render(SIZE,c,new MapRaster.Scene(high,List.of()));
            for(int i=0;i<bare.length;i++) if(bare[i]!=low[i]) expected[i]=low[i];
            assertArrayEquals(expected,WrappedMap.render(SIZE,c,new MapRaster.Scene(high,List.of(m))));
        }
    }
}
