package org.realisticworldgen.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import static org.junit.jupiter.api.Assertions.*;

class AtlasCoarsePatchTests {
    private static final int N=306, RIDGE=0xffd61112, PATCH=0xff11d615;
    private static final MapRaster.Marker PLAYER=new MapRaster.Marker(-280,240,0,MapRaster.Marker.Shape.PLAYER,0);
    private static final MapRaster.Marker FLAG=new MapRaster.Marker(96,-32,0,MapRaster.Marker.Shape.WAYPOINT,0);

    // A level-two page. The last child fills in the footprint of the parent
    // at (4,-4), without changing its representative chunk (6,-2).
    private static int[] page(AtlasPress press,int span,int visits,String biome,int flags,boolean flag) {
        return page(press,span,visits,biome,flags,flag,N);
    }

    private static int[] page(AtlasPress press,int span,int visits,String biome,int flags,boolean flag,int size) {
        var cells=new ArrayList<AtlasStore.Cell>();
        for(int z=-6;z<6;z++) for(int x=-6;x<6;x++) {
            boolean spot=x==1&&z==-1;
            int height=spot?(flags!=0?63:biome.endsWith("volcano")?163:70):168;
            var sample=new AtlasSample(4*x+2,4*z+2,height,54,0,0,spot?biome:"minecraft:jagged_peaks",
                    0,0,0,0,0,0,0,0,0,0,spot?flags:0);
            cells.add(new AtlasStore.Cell(sample,spot?visits:16));
        }
        var c=new MapRaster.Camera(true,0,0,1,0,0,span,16384,63,MapRaster.Layer.RELIEF,
                MapStyle.defaults(),MapCamera.levelFor(span),MapProjection.bounded(16384));
        assertEquals(2,c.level());
        var scene=new MapRaster.Scene(cells,flag?List.of(PLAYER,FLAG):List.of(PLAYER));
        var mask=AtlasInk.survey(size,c,scene);
        int[] symbols=new int[112*16],features=new int[112*16],out=new int[size*size];
        symbols[8*112+8]=RIDGE;
        symbols[8*112+4*16+8]=PATCH; // dry swamp
        features[8*112+8]=PATCH; // volcano
        press.print(size,c,mask,out,symbols,features,null,null,false,scene.markers(),cells);
        return out;
    }

    private static AtlasPress press() {
        int[] terrain=new int[128*16];
        terrain[8*128+5*16+8]=PATCH; // peat bog
        return new AtlasPress(null,null,terrain);
    }

    private static void zoom(String biome,int flags) {
        var screen=press();
        int[] first=page(screen,2480,14,biome,flags,false);
        assertArrayEquals(first,page(screen,2480,15,biome,flags,false));
        assertFalse(Arrays.stream(first).anyMatch(p->p==PATCH));
        int[] cached=page(screen,2560,16,biome,flags,false);
        int[] fresh=page(press(),2560,16,biome,flags,false);
        int at=java.util.stream.IntStream.range(0,fresh.length).filter(i->fresh[i]==PATCH).findFirst().orElseThrow();
        assertEquals(PATCH,cached[at],"Missing "+biome+" on completing the survey");
        assertEquals(1,Arrays.stream(cached).filter(p->p==PATCH).count());
        assertEquals(12,Arrays.stream(cached).filter(p->p==RIDGE).count());
        assertArrayEquals(cached,page(screen,2560,16,biome,flags,false));
        page(screen,2512,16,biome,flags,false);
        assertArrayEquals(cached,page(screen,2560,16,biome,flags,false));
    }

    @Test void isolatedVolcano() {zoom("realistic_worldgen:volcano",0);}
    @Test void wetBog() {zoom("realistic_worldgen:peat_bog",AtlasSample.WATER);}
    @Test void drySwamp() {zoom("minecraft:swamp",0);}

    @Test void reprintingCannotRefillTheSpaceVacatedByAnExchange() {
        var screen=press();
        String volcano="realistic_worldgen:volcano";
        page(screen,2560,15,volcano,0,false,216);
        int[] full=page(screen,2560,16,volcano,0,false,216);
        assertEquals(6,Arrays.stream(full).filter(p->p==RIDGE||p==PATCH).count());
        assertArrayEquals(full,page(screen,2560,16,volcano,0,false,216));
    }

    @Test void unavailableBogStripCannotDisplaceASummit() {
        var screen=new AtlasPress();
        String bog="realistic_worldgen:peat_bog";
        page(screen,2480,15,bog,AtlasSample.WATER,false);
        int[] out=page(screen,2560,16,bog,AtlasSample.WATER,false);
        assertEquals(13,Arrays.stream(out).filter(p->p==RIDGE).count());
    }

    @Test void respectReservedAndCrowdedSites() {
        var screen=press();
        String volcano="realistic_worldgen:volcano";
        page(screen,2480,15,volcano,0,true);
        assertFalse(Arrays.stream(page(screen,2560,16,volcano,0,true)).anyMatch(p->p==PATCH));
        screen=press();
        page(screen,2560,15,volcano,0,false);
        int[] full=page(screen,2560,16,volcano,0,false);
        assertEquals(16,Arrays.stream(full).filter(p->p==RIDGE).count());
        assertFalse(Arrays.stream(full).anyMatch(p->p==PATCH));
    }
}
