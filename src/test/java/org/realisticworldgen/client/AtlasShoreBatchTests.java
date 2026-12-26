package org.realisticworldgen.client;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import static org.junit.jupiter.api.Assertions.*;

class AtlasShoreBatchTests {
    private static final int N=216,X=-7176,Z=7288,WAVE=0xffcc2277;
    private static final AtlasShores.Mask SEA=new AtlasShores.Mask(-1L,0);
    private final AtlasPress press=new AtlasPress();
    private final AtlasShores shores=new AtlasShores();
    private final MapRaster.Scene scene=survey();
    private final int[] sheet=new int[112*16];

    private static MapRaster.Scene survey() {
        var cells=new ArrayList<AtlasStore.Cell>();
        // A survey with both land and water. Loaded sea columns supersede
        // the survey in the middle, but the outer corners stay unmeasured.
        for(int z=-12;z<=12;z++) for(int x=-12;x<=12;x++) {
            boolean wet=Math.floorMod(Math.floorDiv(x,4)+3*Math.floorDiv(z,5),3)==2;
            cells.add(new AtlasStore.Cell(new AtlasSample((X>>4)+x,(Z>>4)+z,wet?63:90,50,0,0,
                    wet?"minecraft:ocean":"minecraft:forest",0,0,0,0,0,0,0,0,0,0,wet?AtlasSample.WATER:0),1));
        }
        return new MapRaster.Scene(cells,List.of(
                new MapRaster.Marker(X-36,Z-27,0,MapRaster.Marker.Shape.WAYPOINT,0),
                new MapRaster.Marker(X+35,Z-27,0,MapRaster.Marker.Shape.WAYPOINT,0),
                new MapRaster.Marker(X,Z,0,MapRaster.Marker.Shape.PLAYER,0)));
    }

    private static MapRaster.Camera view(int span) {
        return new MapRaster.Camera(true,0,0,1,X,Z,span,16384,63,MapRaster.Layer.RELIEF,
                MapStyle.defaults(),0,MapProjection.bounded(16384));
    }

    private static AtlasShores.Mask read(int x,int z) {
        int dx=Math.max(0,Math.abs(x-(X>>4))-2),dz=Math.max(0,Math.abs(z-(Z>>4))-2);
        return dx*dx+dz*dz<=80?SEA:null;
    }

    private int[] print(MapRaster.Camera c,byte[] mask,boolean local) {
        sheet[8*112+6*16+8]=WAVE;
        var pixels=new int[N*N];
        press.print(N,c,mask,pixels,sheet,null,null,null,local,scene.markers(),scene.points());
        return pixels;
    }

    private int[] settle(int first) {
        return readUntil(first,48,401);
    }

    private int[] readUntil(int first,int last,int expected) {
        var c=view(384);
        int[] pixels=null;
        int count=0;
        for(int tick=0;tick<=last;tick++) {
            if(tick>0) shores.tick(this,c,scene.points(),AtlasShoreBatchTests::read);
            if(tick<first||tick>first&&!shores.takeRefresh()) continue;
            var bits=shores.snapshot(this,c,scene.points());
            count=bits.size();
            pixels=print(c,AtlasInk.survey(N,c,scene,bits),!bits.isEmpty());
            shores.uploaded();
        }
        assertEquals(expected,count);
        assertTrue(Arrays.stream(pixels).anyMatch(p->p==WAVE));
        return pixels;
    }

    @Test void aTickOfDelayCannotMoveWavesWhenReturningToTheSameMeasurements() {
        var original=settle(0);
        var wide=view(1536);
        assertTrue(shores.snapshot(this,wide,scene.points()).isEmpty());
        print(wide,AtlasInk.survey(N,wide,scene),false);
        assertArrayEquals(original,settle(1));

        var frozen=new HashMap<Long,AtlasShores.Mask>();
        for(var cell:scene.points()) frozen.put(AtlasShores.key(cell.sample()),new AtlasShores.Mask(-1L,-1L));
        byte[] ice=AtlasInk.survey(N,view(384),scene,frozen);
        assertTrue(Arrays.stream(print(view(384),ice,true)).noneMatch(p->p==WAVE));
        assertTrue(Arrays.stream(print(view(384),new byte[N*N],true)).allMatch(p->p==0));
    }

    @Test void interruptingAPartialReturnCannotReplaceTheOriginalShoreLayout() {
        var original=settle(0);
        var wide=view(1536);
        for(int i=0;i<2;i++) {
            assertTrue(shores.snapshot(this,wide,scene.points()).isEmpty());
            print(wide,AtlasInk.survey(N,wide,scene),false);
            shores.uploaded();
            if(i==0) assertFalse(Arrays.equals(original,readUntil(0,12,100)));
        }
        assertArrayEquals(original,settle(0));
    }

    @Test void firstLocalLayoutIsIndependentOfTheFirstPartialPrint() {
        assertArrayEquals(settle(0),new AtlasShoreBatchTests().settle(5));
    }
}
