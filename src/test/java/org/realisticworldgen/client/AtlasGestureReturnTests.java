package org.realisticworldgen.client;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import static org.junit.jupiter.api.Assertions.*;

class AtlasGestureReturnTests {
    private static final int N=366, PEAK=0xffaa1122, FIELD=0xffaa1133, FALL=0xffaa1144;

    private static int[] tag(int width,int rgb) {
        var sheet=new int[width*16];
        sheet[8*width+8]=rgb;
        return sheet;
    }

    private static MapRaster.Camera pose(MapCamera camera) {
        return MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),camera.atlasLevel());
    }

    private static MapRaster.Scene valley(boolean snow) {
        var cells=new ArrayList<AtlasStore.Cell>();
        for(int z=-29;z<=29;z++) for(int x=-29;x<=29;x++) {
            boolean meadow=x==4&&z==-3||x==-5&&z==2;
            int flags=x==-1?AtlasSample.RIVER|(z==-4?AtlasSample.WATERFALL:0):0;
            String biome=x==-1?"river":meadow?"meadow":snow?"snowy_plains":"jagged_peaks";
            int h=x==-1?63:meadow?120:snow?80:154;
            cells.add(new AtlasStore.Cell(new AtlasSample(x,z,h,h-1,0,0,"minecraft:"+biome,
                    0,0,0,0,0,0,0,0,0,0,flags),1));
        }
        return new MapRaster.Scene(cells,List.of());
    }

    private static int[] print(AtlasPress press,MapCamera camera,MapRaster.Scene scene,boolean local) {
        var c=pose(camera);
        var out=new int[N*N];
        press.print(N,c,AtlasInk.survey(N,c,scene),out,tag(112,PEAK),null,tag(64,FIELD),null,
                local,scene.markers(),scene.points());
        return out;
    }

    @Test void clippedSummitsReturnToTheirSitesAfterAnOutAndBackDrag() {
        checkReturn(384,true);
    }

    @Test void oneWheelStepAndItsInverseCanStayInsideTheSameBand() {
        checkReturn(640,false);
    }

    @Test void fractionalReversalsRecoverThePrintedPageWithoutResettingTheCamera() {
        for(boolean drag:new boolean[]{true,false}) {
            var camera=new MapCamera(MapProjection.wrapped(16384));
            camera.setMode(MapCamera.Mode.REGION,false);
            camera.lookAt(.1,-.75,false);
            camera.zoomTo(drag?384:632.5,false);
            var press=new AtlasPress(tag(128,FALL),null,null);
            var scene=valley(false);
            var original=print(press,camera,scene,drag);
            int[] returned=null;
            for(int dir:new int[]{1,-1}) {
                if(drag) MapInteraction.drag(camera,96*dir,96*.421*dir,N,1);
                else MapInteraction.zoomAt(camera,.625*dir,1,.746,.314,false);
                camera.update(1,false);
                returned=print(press,camera,scene,drag);
                if(dir==1) assertFalse(Arrays.equals(original,returned));
            }
            var fresh=print(new AtlasPress(tag(128,FALL),null,null),camera,scene,drag);
            assertArrayEquals(original,fresh);
            assertArrayEquals(fresh,returned);
        }
    }

    private static void checkReturn(int span,boolean drag) {
        var camera=new MapCamera(MapProjection.wrapped(16384));
        camera.setMode(MapCamera.Mode.REGION,false);
        camera.lookAt(0,0,false);
        camera.zoomTo(span,false);
        var start=pose(camera);
        var press=new AtlasPress(tag(128,FALL),null,null);
        var scene=valley(false);
        var original=print(press,camera,scene,drag);
        assertEquals(2,Arrays.stream(original).filter(p->p==FIELD).count());
        var fall=WrappedMap.screen(N,start,-8,-56);
        assertEquals(FALL,original[(int)fall[1]*N+(int)fall[0]]);
        for(int cycle=0;cycle<2;cycle++) {
            for(int dir:new int[]{1,-1}) {
                if(drag) MapInteraction.drag(camera,96*dir,0,N,1);
                else MapInteraction.zoomAt(camera,dir,1,.5,.5,false);
                camera.update(1,false);
                assertEquals(AtlasPress.band(span),AtlasPress.band(camera.span()));
                var next=print(press,camera,scene,drag);
                if(dir==1) assertFalse(Arrays.equals(original,next));
                else {
                    assertEquals(start,pose(camera));
                    int moved=0;
                    for(int y=0;y<N;y++) for(int x=0;x<N;x++)
                        if(original[y*N+x]==PEAK&&next[y*N+x]!=PEAK) moved++;
                    assertEquals(0,moved,"fully opaque peaks missing from the identical pose");
                    assertArrayEquals(original,next);
                }
            }
        }
        // Different terrain with the very same point count must still win.
        var changed=print(press,camera,valley(true),drag);
        assertFalse(Arrays.stream(changed).anyMatch(p->(p|0xff000000)==PEAK));
        assertArrayEquals(original,print(press,camera,scene,drag));
        assertTrue(Arrays.stream(print(press,camera,new MapRaster.Scene(List.of(),List.of()),drag)).allMatch(p->p==0));
    }
}
