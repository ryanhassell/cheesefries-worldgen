package org.realisticworldgen.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;

import static org.junit.jupiter.api.Assertions.*;

class AtlasLakeBandTests {
    // One 2-block reading repeated in each row of a local 8x8 shore mask.
    private static final long COLUMN=0x0101010101010101L;

    private static boolean ice(int pixel) {
        return switch(pixel&0xffffff) {
            case 0xaacbd0,0xe0eee1,0x92b7bc -> true;
            case 0x68a29b -> false;
            default -> throw new AssertionError("Expected lake interior at "+Integer.toHexString(pixel));
        };
    }

    private static void lake(boolean frozenBand,boolean horizontal,boolean spot) {
        int n=AtlasBook.fit(640,360).size();
        var camera=new MapCamera(MapProjection.bounded(16384));
        camera.setMode(MapCamera.Mode.REGION,false);
        camera.lookAt(0,0,false);
        camera.zoomTo(384,false);
        var c=MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),camera.atlasLevel());
        assertEquals(0,c.level());
        var cells=new ArrayList<AtlasStore.Cell>();
        var shores=new HashMap<Long,AtlasShores.Mask>();
        int flags=AtlasSample.LAKE|(frozenBand?0:AtlasSample.SNOW);
        for(int z=-4;z<4;z++) for(int x=-4;x<4;x++) {
            var s=new AtlasSample(x,z,80,74,0,0,"minecraft:river",0,0,0,0,0,0,0,0,0,0,flags);
            long strip=horizontal?(z==0?0xffL:0):(x==0?COLUMN:0);
            if(spot) strip=x==0&&z==0?1:0;
            cells.add(new AtlasStore.Cell(s,1));
            shores.put(AtlasShores.key(s),new AtlasShores.Mask(-1L,frozenBand?strip:~strip));
        }
        var mask=AtlasInk.survey(n,c,new MapRaster.Scene(cells,List.of()),shores);
        int[] pixels=new int[n*n];
        new AtlasPress().print(n,c,mask,pixels,null,null,null,null,true,List.of(),cells);
        // The press can bend a lead. Count crossings without pinning the artwork.
        int measured=0,printed=0;
        for(int i=n/2-30;i<n/2+30;i++) {
            boolean survey=false,visible=false;
            for(int j=n/2-25;j<n/2+25;j++) {
                int p=horizontal?j*n+i:i*n+j;
                assertTrue(AtlasPress.wet(mask[p]));
                survey|=((mask[p]&AtlasInk.FROZEN)!=0)==frozenBand;
                visible|=ice(pixels[p])==frozenBand;
            }
            if(survey) measured++;
            if(visible) printed++;
        }
        if(spot) {
            assertTrue(measured>0&&measured<=2);
            assertEquals(0,printed,"isolated sample became a square");
        } else {
            assertEquals(60,measured);
            assertEquals(measured,printed,"continuous strip lost in the wash");
        }
    }

    @Test void diagonalIceAndThawSurviveWithoutBridgingAMissingReading() {
        diagonal(true,192,false);
        diagonal(false,304,false); // fractional pixels per reading
        diagonal(true,192,true);
    }

    private static void diagonal(boolean frozen,int n,boolean gap) {
        var c=new MapRaster.Camera(true,0,0,1,0,0,384,16384,63,MapRaster.Layer.RELIEF,
                MapStyle.defaults(),0,MapProjection.bounded(16384));
        var cells=new ArrayList<AtlasStore.Cell>();
        var shores=new HashMap<Long,AtlasShores.Mask>();
        for(int z=-4;z<4;z++) for(int x=-4;x<4;x++) {
            int flags=AtlasSample.LAKE|(frozen?0:AtlasSample.SNOW);
            var s=new AtlasSample(x,z,80,74,0,0,"minecraft:river",0,0,0,0,0,0,0,0,0,0,flags);
            long strip=frozen?(x==z?0x8040201008040201L:0):(x+z==-1?0x0102040810204080L:0);
            if(gap&&x==0&&z==0) strip&=~1L;
            cells.add(new AtlasStore.Cell(s,1));
            shores.put(AtlasShores.key(s),new AtlasShores.Mask(-1L,frozen?strip:~strip));
        }
        var mask=AtlasInk.survey(n,c,new MapRaster.Scene(cells,List.of()),shores);
        int[] pixels=new int[n*n];
        new AtlasPress().print(n,c,mask,pixels,null,null,null,null,true,List.of(),cells);
        for(int y=n/2-20;y<n/2+20;y++) {
            int x=frozen?y:n-1-y;
            boolean visible=false;
            for(int i=x-2;i<=x+2;i++) visible|=ice(pixels[y*n+i])==frozen;
            if(gap&&y==n/2) assertFalse(visible,"filled a missing reading");
            else if(!gap||Math.abs(y-n/2)>3) assertTrue(visible,"lost diagonal at row "+y);
        }
    }

    @Test void thawAcrossFrozenLake() {lake(false,false,false);}
    @Test void iceAcrossOpenLake() {lake(true,true,false);}
    @Test void isolatedReadingsStillBlend() {
        lake(false,false,true);
        lake(true,true,true);
    }
}
