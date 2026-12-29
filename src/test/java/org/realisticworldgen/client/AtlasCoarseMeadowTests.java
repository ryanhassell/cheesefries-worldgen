package org.realisticworldgen.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import static org.junit.jupiter.api.Assertions.*;

class AtlasCoarseMeadowTests {
    private static final int N=306,PEAK=0xffcc2244,FIELD=0xff22cc44;
    private static final MapRaster.Marker PLAYER=new MapRaster.Marker(-140,120,0,MapRaster.Marker.Shape.PLAYER,0);
    private static final MapRaster.Marker FLAG=new MapRaster.Marker(48,-16,0,MapRaster.Marker.Shape.WAYPOINT,0);

    // A 24 by 24 chunk survey as returned by AtlasStore.view at level one.
    // Only the southeast child of the meadow parent at (2,-2) is missing.
    private static List<AtlasStore.Cell> survey(int visits) {
        var cells=new ArrayList<AtlasStore.Cell>();
        for(int z=-6;z<6;z++) for(int x=-6;x<6;x++) {
            boolean patch=x==1&&z==-1;
            var s=new AtlasSample(x*2,z*2,patch?90:155,70,0,0,patch?"minecraft:meadow":"minecraft:jagged_peaks",
                    0,0,0,0,0,0,0,0,0,0,0);
            cells.add(new AtlasStore.Cell(s,patch?visits:4));
        }
        return cells;
    }

    private static int[] page(AtlasPress press,int span,int visits,MapRaster.Marker... markers) {
        var c=new MapRaster.Camera(true,0,0,1,0,0,span,16384,63,MapRaster.Layer.RELIEF,
                MapStyle.defaults(),MapCamera.levelFor(span),MapProjection.bounded(16384));
        assertEquals(1,c.level());
        var scene=new MapRaster.Scene(survey(visits),List.of(markers));
        var mask=AtlasInk.survey(N,c,scene);
        var peaks=new int[112*16];
        var fields=new int[64*16];
        peaks[8*112+8]=PEAK;
        fields[8*64+8]=FIELD;
        int[] out=new int[N*N];
        press.print(N,c,mask,out,peaks,null,fields,null,false,scene.markers(),scene.points());
        for(int i=0;i<out.length;i++) if(out[i]==FIELD) assertEquals(8,mask[i]);
        return out;
    }

    @Test void completingAnExistingParentCanReplaceOneBlockingSummit() {
        var press=new AtlasPress();
        int[] partial=page(press,1280,3,PLAYER);
        assertFalse(Arrays.stream(partial).anyMatch(p->p==FIELD));
        int[] full=page(press,1280,4,PLAYER);
        int[] fresh=page(new AtlasPress(),1280,4,PLAYER);
        int at=java.util.stream.IntStream.range(0,fresh.length).filter(i->fresh[i]==FIELD).findFirst().orElseThrow();
        assertEquals(FIELD,full[at],"A final visit expanded the meadow without increasing the parent count");
        assertEquals(Arrays.stream(partial).filter(p->p==PEAK).count(),Arrays.stream(full).filter(p->p==PEAK||p==FIELD).count());
        for(int i=0;i<full.length;i++) if(partial[i]==PEAK&&Math.max(Math.abs(i%N-at%N),Math.abs(i/N-at/N))>=16)
            assertEquals(PEAK,full[i],"An unrelated summit moved");
        assertArrayEquals(full,page(press,1280,4,PLAYER));
        page(press,1240,4,PLAYER);
        assertArrayEquals(full,page(press,1280,4,PLAYER));
        assertFalse(Arrays.stream(page(press,1280,4,PLAYER,FLAG)).anyMatch(p->p==FIELD));
    }

    @Test void finishingAParentDuringZoomDoesNotHideTheMeadow() {
        var press=new AtlasPress();
        int[] partial=page(press,1240,2,PLAYER);
        assertArrayEquals(partial,page(press,1240,3,PLAYER));
        assertFalse(Arrays.stream(partial).anyMatch(p->p==FIELD));
        var revised=page(press,1280,4,PLAYER);
        assertEquals(1,Arrays.stream(revised).filter(p->p==FIELD).count());
    }
}
