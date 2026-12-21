package org.realisticworldgen.client;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.GlobeChart;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.atlas.MapRaster;
import org.realisticworldgen.atlas.MapStyle;

import static org.junit.jupiter.api.Assertions.*;

class GlobeHaloTests {
    private static final int SIDE=16384, SIZE=256, LAND=0xff516d47;

    private static MapRaster.Camera view(boolean regional,double yaw,double pitch,double zoom,MapStyle style) {
        return new MapRaster.Camera(regional,yaw,pitch,zoom,0,0,SIDE,SIDE,63,
                MapRaster.Layer.RELIEF,style,4,MapProjection.bounded(SIDE));
    }

    private static int[] square(int sky) {
        int[] pixels=new int[SIZE*SIZE];
        Arrays.fill(pixels,sky);
        for(int y=64;y<192;y++) Arrays.fill(pixels,y*SIZE+64,y*SIZE+192,LAND);
        return pixels;
    }

    @Test void blueFadesAroundTheCornerAndLeavesStarsVisibleAfterUpload() {
        var style=GlobeDesk.skyStyle(MapStyle.defaults());
        assertEquals(0,style.background());
        int[] pixels=square(0);
        GlobeHalo.paint(pixels,SIZE,view(false,0,0,1,style));
        int start=128*SIZE+64;
        assertEquals(LAND,pixels[start+1]);
        assertNotEquals(LAND,pixels[start]);
        assertEquals(255,pixels[start]>>>24);
        int limb=pixels[start-1];
        assertTrue((limb>>>24)>210&&(limb&255)>(limb>>>8&255)&&(limb>>>8&255)>(limb>>>16&255));
        int last=255;
        for(int step=1;step<=32;step++) {
            int alpha=pixels[start-step]>>>24;
            assertTrue(alpha<=last,"flare at "+step);
            last=alpha;
        }
        int corner=pixels[63*SIZE+63]>>>24;
        assertTrue(corner<(limb>>>24)&&corner>(pixels[start-2]>>>24));
        assertEquals(0,pixels[start-32]);
        assertEquals(0,pixels[0]);
        assertSame(pixels,MapFramePolicy.nativePixels(pixels));
        assertEquals(limb>>>24,pixels[start-1]>>>24);
        assertEquals(limb&255,pixels[start-1]>>>16&255);
        assertEquals(limb>>>16&255,pixels[start-1]&255);
    }

    @Test void opaqueCustomSkyStaysOpaqueAndRegionalPixelsAreUntouched() {
        var style=GlobeDesk.skyStyle(MapStyle.defaults().withColor("background",0xff281b37));
        int[] pixels=square(style.background()), original=pixels.clone();
        GlobeHalo.paint(pixels,SIZE,view(true,0,0,1,style));
        assertArrayEquals(original,pixels);
        GlobeHalo.paint(pixels,SIZE,view(false,0,0,1,style));
        assertTrue(Arrays.stream(pixels).allMatch(color->color>>>24==255));
        assertEquals(style.background(),pixels[0]);
        assertNotEquals(style.background(),pixels[128*SIZE+63]);
        assertEquals(LAND,pixels[128*SIZE+128]);
    }

    @Test void realRidgeAndRotatingCubeEachCarryTheirOwnOutline() {
        int n=384;
        byte[] land=new byte[n*n];
        short[] heights=new short[land.length];
        // At 384 columns the east fold (45 degrees) lies between 239 and
        // 240. Carry the crest across it so both faces share raised cells.
        for(int z=160;z<224;z++) for(int x=224;x<256;x++) {
            double r=Math.hypot((x-239.5)/14,(z-191.5)/30);
            if(r>=1) continue;
            land[z*n+x]=6;
            heights[z*n+x]=(short)(63+Math.round(320*Math.min(1,1.5*(1-r))));
        }
        var chart=new GlobeChart(SIDE,63,false,n,land,heights,List.of());
        var scene=new MapRaster.Scene(List.of(),List.of());
        var style=GlobeDesk.skyStyle(MapStyle.defaults());
        int[] transfer=null;
        for(double yaw:new double[]{0,.58,-.7}) {
            var camera=view(false,yaw,yaw*.6,1,style);
            var off=view(false,yaw,yaw*.6,1,style.withRelief(0));
            var flat=MapRaster.renderGlobe(SIZE,off,scene,null,chart);
            var flatHalo=flat.clone();
            GlobeHalo.paint(flatHalo,SIZE,off);
            transfer=MapRaster.renderGlobe(SIZE,camera,scene,transfer,chart);
            var original=transfer.clone();
            GlobeHalo.paint(transfer,SIZE,camera);
            int outer=0,raised=0,growth=0;
            for(int y=1;y<SIZE-1;y++) for(int x=1;x<SIZE-1;x++) {
                int i=y*SIZE+x;
                if(flat[i]!=0&&original[i]==0) fail("Hole in relief at "+x+","+y);
                if(flat[i]==0&&original[i]!=0) growth++;
                boolean beside=original[i-1]!=0||original[i+1]!=0||original[i-SIZE]!=0||original[i+SIZE]!=0;
                if(original[i]==0&&beside) {
                    assertTrue((transfer[i]>>>24)>210);
                    outer++;
                    // Verify the first sky pixel beyond the raised rock is
                    // brighter than the same coordinate in the flat halo.
                    if(yaw==0&&x>SIZE*.77+2&&original[i-1]!=0&&flat[i-1]==0) {
                        assertTrue((transfer[i]>>>24)>(flatHalo[i]>>>24));
                        raised++;
                    }
                } else if(original[i]!=0&&original[i-1]!=0&&original[i+1]!=0
                        &&original[i-SIZE]!=0&&original[i+SIZE]!=0&&transfer[i]!=original[i]) {
                    fail("Changed interior at "+x+","+y);
                }
            }
            assertTrue(outer>SIZE);
            if(yaw>=0) assertTrue(growth>100,"Relief failed to extend the flat silhouette");
            if(yaw==0) assertTrue(raised>=24,"Missing luminous crest along the east fold");
        }
    }

    @Test void croppedCubeAndEmptyFramesDoNotGlowAlongTheTextureBoundary() {
        var camera=view(false,.5,.2,2.2,GlobeDesk.skyStyle(MapStyle.defaults()));
        for(int size:new int[]{512,256,64,257}) {
            int[] pixels=new int[size*size];
            for(int color:new int[]{LAND,0}) {
                Arrays.fill(pixels,color);
                GlobeHalo.paint(pixels,size,camera);
                assertTrue(Arrays.stream(pixels).allMatch(pixel->pixel==color));
            }
        }
    }
}
