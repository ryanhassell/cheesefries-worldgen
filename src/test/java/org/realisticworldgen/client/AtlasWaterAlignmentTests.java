package org.realisticworldgen.client;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.atlas.AtlasSample.*;

class AtlasWaterAlignmentTests {
    static MapRaster.Camera camera(int n,int span,int dx,int dz) {
        var c=new MapCamera(MapProjection.bounded(16384));
        c.setMode(MapCamera.Mode.REGION,false);
        c.lookAt(-104,-104,false);
        c.zoomTo(span,false);
        MapInteraction.drag(c,dx,dz,n,1);
        return MapRaster.Camera.of(c,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),c.atlasLevel());
    }

    static AtlasStore.Cell cell(int x,int z,int flags) {
        boolean cold=x< -7;
        return new AtlasStore.Cell(new AtlasSample(x,z,74,52,0xff31558d,cold?0xff385181:0xff237bba,
                cold?"minecraft:cold_ocean":"minecraft:ocean",cold?-.7f:.4f,.5f,0,0,0,0,0,0,0,0,flags),1);
    }

    @Test void ordinaryPanNeverOpensPaperSeamsInSurveyedOcean() {
        var cells=new ArrayList<AtlasStore.Cell>();
        for(int z=-21;z<=5;z++) for(int x=-21;x<=5;x++)
            cells.add(cell(x,z,WATER|DEPTH_KNOWN));
        int n=216;
        for(int d:new int[]{15,16,17}) {
            var c=camera(n,384,d,d);
            var bits=AtlasInk.survey(n,c,new MapRaster.Scene(cells,List.of()));
            int[] out=new int[n*n];
            new AtlasPress().print(n,c,bits,out,null,null,null,null);
            // The 16-pixel drag puts the centre of texel (47,47) on (-240,-240).
            for(int p=0;p<bits.length;p++) {
                if(bits[p]!=7||(out[p]&0xffffff)!=0x68a29b)
                    fail("Ocean split at "+p%n+","+p/n+" after drag "+d);
            }
        }
    }

    @Test void aFrozenChunkStopsAtTheFirstUnsurveyedPixelCentre() {
        int n=184;
        var c=camera(n,384,0,0);
        var lake=cell(-3,-7,WATER|LAKE|SNOW);
        var mask=AtlasInk.survey(n,c,new MapRaster.Scene(List.of(lake),List.of()));
        for(int p=0;p<mask.length;p++) {
            var at=MapInteraction.pick(n,c,p%n+.5,p/n+.5);
            boolean known=Math.floor(at[0]/16)==-3&&Math.floor(at[1]/16)==-7;
            if((mask[p]!=0)!=known||((mask[p]&AtlasInk.FROZEN)!=0)!=known)
                fail("Ice footprint disagrees with the cursor at "+p%n+","+p/n);
        }
    }

    @Test void partialIceAndDryBanksUseTheSameTwoBlockSamplesAsThePointer() {
        int n=184;
        var lake=cell(-7,-7,WATER|LAKE|SNOW);
        var scene=new MapRaster.Scene(List.of(lake),List.of());
        var bits=new AtlasShores.Mask(0x7e7e7e7e7e7e7e7eL,0x5a5a5a5a5a5a5a5aL);
        for(int span:new int[]{96,384,512}) for(int dx:new int[]{0,1,15,16}) {
            var c=camera(n,span,dx,0);
            var mask=AtlasInk.survey(n,c,scene,Map.of(AtlasShores.key(lake.sample()),bits));
            for(int p=0;p<mask.length;p++) {
                var at=MapInteraction.pick(n,c,p%n+.5,p/n+.5);
                int x=(int)Math.floor(at[0])+112,z=(int)Math.floor(at[1])+112;
                if(x<0||x>=16||z<0||z>=16) continue;
                long bit=1L<<(8*(z/2)+x/2);
                if(AtlasPress.wet(mask[p])!=((bits.wet()&bit)!=0)
                        ||((mask[p]&AtlasInk.FROZEN)!=0)!=((bits.ice()&bit)!=0))
                    fail("Wrong 2x2 sample at "+p%n+","+p/n+" span "+span+" drag "+dx);
            }
        }
    }

    @Test void aTransparentRippleCentreCannotAnchorOnTheFrozenSideOfASeam() {
        seamRipples(true);
    }

    @Test void aSmoothedSandbarCannotTakePartOfARippleAtTheNextZoomBand() {
        seamRipples(false);
    }

    private static void seamRipples(boolean ice) {
        int n=432,tag=0xffcc2277;
        var cells=new ArrayList<AtlasStore.Cell>();
        var readings=new HashMap<Long,AtlasShores.Mask>();
        for(int z=-16;z<16;z++) for(int x=-16;x<16;x++) {
            var lake=cell(x,z,WATER);
            cells.add(lake);
            // Two dry sample rows straddle z=0 in the sandbar case.
            long wet=-1L;
            if(!ice&&x>=-9&&x<10) {
                if(z==-1) wet>>>=8;
                if(z==0) wet<<=8;
            }
            readings.put(AtlasShores.key(lake.sample()),new AtlasShores.Mask(wet,ice&&z<0?-1L:0L));
        }
        var camera=new MapCamera(MapProjection.bounded(16384));
        camera.setMode(MapCamera.Mode.REGION,false);
        camera.lookAt(0,0,false);
        var press=new AtlasPress();
        var scene=new MapRaster.Scene(cells,List.of());
        // Tag the lower crest only on ice, and both crests over the bar.
        int[] waves=new int[112*16];
        waves[14*112+6*16+8]=tag;
        if(!ice) waves[2*112+6*16+8]=tag;
        for(int span:new int[]{512,448,384,448,512}) {
            camera.zoomTo(span,false);
            var c=MapRaster.Camera.of(camera,63,MapRaster.Layer.RELIEF,MapStyle.defaults(),camera.atlasLevel());
            byte[] mask=AtlasInk.survey(n,c,scene,readings);
            int[] out=new int[n*n];
            press.print(n,c,mask,out,waves,null,null,null,true,List.of(),cells);
            int count=0;
            for(int p=0;p<out.length;p++) if((out[p]&0xffffff)==(tag&0xffffff)) {
                count++;
                assertTrue(AtlasPress.wet(mask[p])&&(mask[p]&AtlasInk.FROZEN)==0,"crest at "+p+" span "+span);
                if(ice) assertEquals(0,mask[p-6*n]&AtlasInk.FROZEN,"anchor at "+p+" span "+span);
                else assertTrue((p>=12*n&&(out[p-12*n]&0xffffff)==(tag&0xffffff))
                        ||(p+12*n<out.length&&(out[p+12*n]&0xffffff)==(tag&0xffffff)),"partial ripple");
            }
            assertTrue(count>0);
        }
    }
}
