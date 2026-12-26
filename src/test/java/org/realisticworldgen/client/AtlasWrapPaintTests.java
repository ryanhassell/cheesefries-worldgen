package org.realisticworldgen.client;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import static org.junit.jupiter.api.Assertions.*;

class AtlasWrapPaintTests {
    private static final MapProjection.Surface WRAPPED=MapProjection.wrapped(16384);

    private static MapRaster.Camera camera(double x,double z,boolean wrapped) {
        return new MapRaster.Camera(true,0,0,1,x,z,384,16384,63,MapRaster.Layer.RELIEF,
                MapStyle.defaults(),0,wrapped?WRAPPED:MapProjection.bounded(16384));
    }

    private static int[] shoreline(MapRaster.Camera camera) {
        int n=216;
        byte[] mask=new byte[n*n];
        for(int p=0;p<mask.length;p++) {
            int x=p%n,y=p/n;
            int shore=86+(y/8)%8;
            mask[p]=(byte)(x<shore?4:x<shore+40?7|AtlasInk.FROZEN:x<165?7:3);
        }
        int[] out=new int[n*n];
        new AtlasPress().print(n,camera,mask,out,null,null,null,null,true,List.of());
        return out;
    }

    @Test void identicalBanksKeepTheirInkWhenTheCentreWrapsOnEitherAxis() {
        for(boolean east:new boolean[]{true,false}) {
            var a=camera(east?8191.999999:7,east?7:8191.999999,true);
            var b=camera(east?-8191.999999:7,east?7:-8191.999999,true);
            var preview=MapFramePolicy.preview(a,b);
            assertEquals(0,Math.round(preview.x()*216));
            assertEquals(0,Math.round(preview.y()*216));
            assertArrayEquals(shoreline(a),shoreline(b));
        }
    }

    @Test void fractionalDragWithinTheSameInkPixelKeepsTheShore() {
        assertArrayEquals(shoreline(camera(-103.63,-103.63,false)),
                shoreline(camera(-103.74,-103.74,false)));
    }

    @Test void playerExclusionUsesTheVisibleHeadingPixel() {
        int n=216;
        byte[] mask=new byte[n*n];
        Arrays.fill(mask,(byte)4);
        int[] trees=new int[112*16];
        Arrays.fill(trees,0xffcc2277);
        int[] before=new int[n*n],after=new int[n*n];
        var camera=camera(0,0,false);
        // Exactly the same heading pixel on either side of an integer projection.
        // Sweep across trunks so the edge of the reserved area is exercised.
        for(int x=54;x<64;x+=2) {
            var left=new MapRaster.Marker((x-108-.01)*384/n,0,0,MapRaster.Marker.Shape.PLAYER,0);
            var right=new MapRaster.Marker((x-108+.01)*384/n,0,0,MapRaster.Marker.Shape.PLAYER,0);
            new AtlasPress().print(n,camera,mask,before,trees,null,null,null,true,List.of(left));
            new AtlasPress().print(n,camera,mask,after,trees,null,null,null,true,List.of(right));
            assertArrayEquals(before,after,"player x="+x);
        }
    }
}
