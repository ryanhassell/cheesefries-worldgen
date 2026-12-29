package org.realisticworldgen.client;

import java.io.IOException;
import java.util.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;

import static org.junit.jupiter.api.Assertions.*;

class AtlasRiverFootprintTests {
    private static final int N=192,INK=0xffab1267;
    private static final long DIAGONAL=0x8040201008040201L;

    // Tag only opaque ink. A transparent corner may legitimately span the river.
    private static int[] sheet(String name) throws IOException {
        try(var in=AtlasRiverFootprintTests.class.getResourceAsStream(
                "/assets/realistic_worldgen/textures/gui/atlas_"+name+".png")) {
            assertNotNull(in);
            var image=ImageIO.read(in);
            int w=image.getWidth(),h=image.getHeight();
            int[] pixels=image.getRGB(0,0,w,h,null,0,w);
            for(int i=0;i<pixels.length;i++) pixels[i]=(pixels[i]>>>24)>=128?INK:0;
            return pixels;
        }
    }

    private static MapRaster.Camera view(int span) {
        return new MapRaster.Camera(true,0,0,1,-5584,-1104,span,16384,63,MapRaster.Layer.RELIEF,
                MapStyle.defaults(),0,MapProjection.bounded(16384));
    }

    private static void crossing(boolean frozen,boolean rock) throws IOException {
        var cells=new ArrayList<AtlasStore.Cell>();
        var shores=new HashMap<Long,AtlasShores.Mask>();
        for(int z=-4;z<4;z++) for(int x=-4;x<4;x++) {
            long wet=x==z?DIAGONAL:0;
            // Keep the field test's meadow confined to the diagonal river chunks.
            String biome=!rock&&wet!=0?"minecraft:meadow":"minecraft:stony_shore";
            var s=new AtlasSample(-349+x,-69+z,71,63,0,0,biome,0,0,0,0,0,0,0,0,0,0,
                    wet==0?0:AtlasSample.RIVER|(frozen?AtlasSample.SNOW:0));
            cells.add(new AtlasStore.Cell(s,1));
            shores.put(AtlasShores.key(s),new AtlasShores.Mask(wet,frozen?wet:0));
        }
        var press=new AtlasPress(null,null,rock?sheet("landforms"):null,rock?null:sheet("variants"));
        int[] fields=rock?null:sheet("fields");
        var plain=new AtlasPress();
        var scene=new MapRaster.Scene(cells,List.of());
        int[] bank=new int[N*N],page=new int[N*N],first=null;
        int count=0;
        for(int span:new int[]{256,192,128,192,256}) {
            var c=view(span);
            var mask=AtlasInk.survey(N,c,scene,shores);
            plain.print(N,c,mask,bank,null,null,null,null,true,List.of(),cells);
            press.print(N,c,mask,page,null,null,fields,null,true,List.of(),cells);
            for(int p=0;p<page.length;p++) if((page[p]|0xff000000)==INK) {
                count++;
                boolean river=switch(bank[p]&0xffffff) {
                    case 0x68a29b,0xa7c9aa,0x57948b,0xd4e7d8,0x7fa7ad,0xaacbd0,0xe0eee1,0x92b7bc -> true;
                    default -> false;
                };
                if(river||AtlasPress.wet(mask[p])) fail("land ink over channel at "+p%N+","+p/N+" span "+span);
            }
            if(first==null) first=page.clone();
            else if(span==256) assertArrayEquals(first,page);
        }
        assertTrue(count>0,"lost dry impressions");
    }

    @Test void fieldCornersStayOffTheRiver() throws IOException {crossing(false,false);}
    @Test void stonyShoreKeepsItsRocksOffIce() throws IOException {crossing(true,true);}

    @Test void samePlateStillMarksAnExplicitlyWetBlockField() throws IOException {
        var sample=new AtlasSample(-349,-69,71,63,0,0,"realistic_worldgen:block_field",
                0,0,0,0,0,0,0,0,0,0,AtlasSample.WATER);
        byte[] mask=new byte[N*N];
        Arrays.fill(mask,AtlasInk.kind(sample,63));
        assertTrue(AtlasPress.wet(mask[0]));
        var page=new int[N*N];
        new AtlasPress(null,null,sheet("landforms")).print(N,view(256),mask,page,null,null,null,null);
        assertTrue(Arrays.stream(page).anyMatch(p->p==INK));
    }
}
