package org.realisticworldgen.client;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import static org.junit.jupiter.api.Assertions.*;

class AtlasBankLayoutTests {
    private static final int N=216, GROVE=0xffcc2277, FOREST=0xffcc2278, PEAK=0xffcc2279, FALL=0xffcc227a;

    // One cherry grove between ridges and a two-chunk bend. The ragged
    // western survey edge cuts through a forest. One fall is downstream.
    private static MapRaster.Scene bend(int cx,int bank) {
        var points=new ArrayList<AtlasStore.Cell>();
        for(int z=-9;z<=9;z++) for(int x=-9;x<=9;x++) {
            if(x<(-6+(z&1))||z>5&&x<=-2) continue;
            int left=bank+Math.floorDiv((z+1)*(z+1),8);
            boolean wet=x==left||x==left+1;
            String biome=x==0&&z==0?"cherry_grove":wet?"river":x<0&&z>0?"forest":"jagged_peaks";
            int flags=wet?AtlasSample.RIVER:0;
            if(z==4&&x==left) flags|=AtlasSample.WATERFALL;
            points.add(new AtlasStore.Cell(new AtlasSample(cx+x,z,64,63,0,0,"minecraft:"+biome,
                    0,0,0,0,0,0,0,0,0,0,flags),1));
        }
        return new MapRaster.Scene(points,List.of());
    }

    private static int[] tag(int width,int tile,int color) {
        var data=new int[width*16];
        for(int y=0;y<16;y++) Arrays.fill(data,y*width+tile*16,y*width+tile*16+16,color);
        return data;
    }

    private static AtlasPress press() {
        return new AtlasPress(tag(128,0,FALL),tag(128,5,GROVE),null);
    }

    private static int[] render(AtlasPress press,MapRaster.Scene scene,int x,int span,boolean local) {
        var cam=new MapRaster.Camera(true,0,0,1,x,8,span,16384,63,MapRaster.Layer.RELIEF,
                MapStyle.defaults(),0,MapProjection.bounded(16384));
        var readings=new HashMap<Long,AtlasShores.Mask>();
        if(local) for(var cell:scene.points()) {
            var s=cell.sample();
            readings.put(AtlasShores.key(s),new AtlasShores.Mask(s.has(AtlasSample.RIVER)?-1L:0,0));
        }
        byte[] mask=AtlasInk.survey(N,cam,scene,readings);
        assertArrayEquals(AtlasInk.survey(N,cam,scene),mask);
        int[] out=new int[N*N],sheet=tag(112,3,FOREST);
        for(int y=0;y<16;y++) Arrays.fill(sheet,y*112,y*112+16,PEAK);
        press.print(N,cam,mask,out,sheet,null,null,null,local,List.of(),scene.points());
        for(int p=0;p<mask.length;p++) if(mask[p]==0&&out[p]!=0) fail("Ink on unvisited pixel "+p);
        for(int tag:new int[]{FOREST,PEAK,FALL,GROVE}) assertEquals(0,count(out,tag)%256);
        return out;
    }

    private static long count(int[] out,int tag) {
        return Arrays.stream(out).filter(p->(p|0xff000000)==tag).count();
    }

    @Test void smallGroveFitsOnTheDrySideOfItsCellBesidePeaks() {
        var scene=bend(-1,2);
        var press=press();
        var page=render(press,scene,-8,448,true);
        assertEquals(256,count(page,GROVE));
        assertEquals(256,count(page,FALL));
        assertTrue(count(page,PEAK)>0&&count(page,FOREST)>0);
        var pan=render(press,scene,48,448,true);
        for(int p=0;p<page.length;p++) if(page[p]==GROVE) assertEquals(GROVE,pan[p-27]);
        // Move the bend one chunk closer. The former anchor must now yield.
        assertEquals(0,count(render(press,bend(-1,1),-8,448,true),GROVE));
    }

    @Test void temporaryLossOfLocalReadingsDuringPanCannotReplaceFineAnchors() {
        var scene=bend(-11,1);
        var press=press();
        var start=render(press,scene,-168,256,true);
        assertEquals(256,count(start,GROVE));
        render(press,scene,-136,256,true);
        render(press,scene,-168,256,false);
        var restored=render(press,scene,-168,256,true);
        assertEquals(256,count(restored,GROVE));
        for(int p=0;p<start.length;p++) if(start[p]==GROVE||start[p]==FALL)
            assertEquals(start[p],restored[p]);
    }

    @Test void aMeasuredInletRulesOutEvenACachedTrunkOnSmoothedLand() {
        int n=512;
        var cam=new MapRaster.Camera(true,0,0,1,-7176,7288,512,16384,63,MapRaster.Layer.RELIEF,
                MapStyle.defaults(),0,MapProjection.bounded(16384));
        var cells=new ArrayList<AtlasStore.Cell>();
        for(int z=-4;z<=4;z++) for(int x=-4;x<=4;x++) {
            boolean island=x>=-2&&x<=1&&Math.abs(z)<=2;
            String biome=!island?"river":x==1&&z==-1?"cherry_grove":
                    x==-1&&z==0?"meadow":"jagged_peaks";
            cells.add(new AtlasStore.Cell(new AtlasSample(-449+x,455+z,63,63,0,0,"minecraft:"+biome,
                    0,0,0,0,0,0,0,0,0,0,island?0:AtlasSample.RIVER|AtlasSample.WATER|
                    (x==2&&z==-1?AtlasSample.WATERFALL:0)),1));
        }
        var scene=new MapRaster.Scene(cells,List.of());
        var grove=cells.stream().map(AtlasStore.Cell::sample).filter(s->s.biome().endsWith("cherry_grove"))
                .findFirst().orElseThrow();
        var wild=new int[128*16];
        wild[8*128+5*16+8]=GROVE;
        int[] fields=new int[64*16];
        fields[8*64+8]=0xff249955;
        int[] falls=tag(128,0,FALL);
        var cached=new AtlasPress(falls,wild,null);
        int[] out=new int[n*n];
        int first=-1;
        // The top half-row of this grove now connects to water to its east.
        for(var press:List.of(cached,cached,new AtlasPress(falls,wild,null))) {
            long wet=first<0?0:0xf0;
            byte[] mask=AtlasInk.survey(n,cam,scene,Map.of(AtlasShores.key(grove),new AtlasShores.Mask(wet,0)));
            press.print(n,cam,mask,out,null,null,fields,null,true,List.of(),cells);
            assertEquals(1,count(out,GROVE));
            assertEquals(256,count(out,FALL));
            assertEquals(1,count(out,0xff249955));
            int trunk=java.util.stream.IntStream.range(0,out.length).filter(i->out[i]==GROVE).findFirst().orElseThrow();
            if(first>=0) assertTrue(AtlasPress.wet(mask[first]));
            else first=trunk;
            assertFalse(AtlasPress.wet(mask[trunk]),"Trunk on a measured wet sample");
        }
    }
}
