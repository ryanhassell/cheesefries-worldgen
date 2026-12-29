package org.realisticworldgen.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.fabric.AtlasPackets.*;

import static org.junit.jupiter.api.Assertions.*;

class MapAtlasGroundTests {
    private static final int N=128;
    private static final MapRaster.Camera CAMERA=new MapRaster.Camera(true,0,0,1,0,0,384,16384,63,
            MapRaster.Layer.RELIEF,MapStyle.defaults(),0,MapProjection.bounded(16384));

    private static View page() {
        var cells=new ArrayList<AtlasStore.Cell>();
        for(int z=-12;z<12;z++) for(int x=-12;x<12;x++) {
            var s=new AtlasSample(x,z,73,63,0,0,"minecraft:forest",0,0,0,0,0,0,0,0,0,0,
                    x>=0?AtlasSample.WATER:0);
            cells.add(new AtlasStore.Cell(s,1));
        }
        return new View(1,"minecraft:overworld",16384,0,63,0,false,false,576,
                0,0,0,0,false,List.of(),4,true,cells);
    }

    @Test void onlyTheSameConfirmedSurveyAndExactCameraShareGround() {
        var slot=new MapAtlasReopen();
        var a=page();
        var first=slot.ground(a,CAMERA,N);
        assertNotNull(first);
        assertSame(first,slot.ground(a.withOthers(List.of(new PlayerMarker("Sam",5,8))),CAMERA,N));
        assertNull(slot.ground(a.withPage(0,false,a.points()),CAMERA,N));
        assertNotSame(first,slot.ground(page(),CAMERA,N));
        var second=slot.ground(a,CAMERA,N);
        var elevated=new View(2,a.dimension(),16384,0,63,0,true,false,576,0,0,0,0,false,List.of(),4,true,a.points());
        assertNotSame(second,slot.ground(elevated,CAMERA,N));
        var moved=new MapRaster.Camera(true,0,0,1,.25,0,384,16384,63,CAMERA.layer(),CAMERA.style(),0,CAMERA.surface());
        var sized=slot.ground(a,CAMERA,N+1);
        assertNotSame(sized,slot.ground(a,CAMERA,N));
        var shifted=slot.ground(a,moved,N);
        assertNotSame(shifted,slot.ground(a,CAMERA,N));
        var prior=slot.ground(a,CAMERA,N);
        slot.clear();
        assertNotSame(prior,slot.ground(a,CAMERA,N));
    }

    private static int[] print(View view,byte[] mask,boolean local,List<MapRaster.Marker> markers,AtlasPress.Ground ground) {
        int[] page=new int[N*N],sheet=new int[112*16];
        Arrays.fill(sheet,0xfffa1155);
        new AtlasPress().print(N,CAMERA,mask,page,sheet,null,null,null,local,markers,view.points(),ground);
        return page;
    }

    @Test void printAgainWithNewReservationsAndNoOldInk() {
        var view=page();
        var ground=new MapAtlasReopen().ground(view,CAMERA,N);
        var mask=AtlasInk.survey(N,CAMERA,new MapRaster.Scene(view.points(),List.of()));
        var plain=print(view,mask,false,List.of(),null);
        var first=print(view,mask,false,List.of(),ground);
        assertArrayEquals(plain,first);
        Arrays.fill(first,0);
        var pins=new ArrayList<MapRaster.Marker>();
        for(int z=-180;z<=180;z+=24) for(int x=-180;x<=180;x+=24)
            pins.add(new MapRaster.Marker(x,z,0,MapRaster.Marker.Shape.OTHER,0));
        var reserved=print(view,mask,false,pins,null);
        assertFalse(Arrays.equals(plain,reserved));
        assertArrayEquals(reserved,print(view,mask,false,pins,ground));
        assertArrayEquals(plain,print(view,mask,false,List.of(),ground));
    }

    @Test void localSmoothingAndIceChangesRedoTheWashEvenOnTheSamePage() {
        var view=page();
        var ground=new MapAtlasReopen().ground(view,CAMERA,N);
        var mask=AtlasInk.survey(N,CAMERA,new MapRaster.Scene(view.points(),List.of()));
        var preview=print(view,mask,false,List.of(),ground);
        var water=print(view,mask,true,List.of(),null);
        assertFalse(Arrays.equals(preview,water));
        assertArrayEquals(water,print(view,mask,true,List.of(),ground));
        int p=N*N/2+N*3/4;
        mask[p]|=AtlasInk.FROZEN;
        assertArrayEquals(print(view,mask,true,List.of(),null),print(view,mask,true,List.of(),ground));
        for(int i=0;i<mask.length;i++) if(AtlasPress.wet(mask[i])) mask[i]|=AtlasInk.FROZEN;
        var frozen=print(view,mask,true,List.of(),null);
        assertFalse(Arrays.equals(water,frozen));
        assertArrayEquals(frozen,print(view,mask,true,List.of(),ground));
        assertArrayEquals(frozen,print(view,mask.clone(),true,List.of(),ground));
        for(int i=0;i<mask.length;i++) mask[i]&=~AtlasInk.FROZEN;
        assertArrayEquals(water,print(view,mask,true,List.of(),ground));
    }
}
