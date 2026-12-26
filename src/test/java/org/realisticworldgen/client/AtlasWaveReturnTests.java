package org.realisticworldgen.client;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.realisticworldgen.atlas.*;
import static org.junit.jupiter.api.Assertions.*;

class AtlasWaveReturnTests {
    private static final int X=-7176,Z=7288,N=216;
    private static final int WAVE=0xffcc2277,RIPPLE=0xffcc2278;
    private static final List<MapRaster.Marker> MARKS=List.of(
            new MapRaster.Marker(X-36,Z-27,0,MapRaster.Marker.Shape.WAYPOINT,0),
            new MapRaster.Marker(X+35,Z-27,0,MapRaster.Marker.Shape.WAYPOINT,0),
            new MapRaster.Marker(X,Z,0,MapRaster.Marker.Shape.PLAYER,0));

    private static int[] page(AtlasPress press,List<AtlasStore.Cell> cells,int dx,int span,int level,boolean local) {
        var c=new MapRaster.Camera(true,0,0,1,X+dx,Z,span,16384,63,MapRaster.Layer.RELIEF,
                MapStyle.defaults(),level,MapProjection.bounded(16384));
        // All local readings confirm open water. Only the press smoothing mode changes.
        byte[] mask=AtlasInk.survey(N,c,new MapRaster.Scene(cells,MARKS));
        int[] sheet=new int[112*16],banks=new int[64*16],out=new int[N*N];
        sheet[8*112+6*16+8]=WAVE;
        banks[8*64+2*16+8]=RIPPLE;
        press.print(N,c,mask,out,sheet,null,null,banks,local,MARKS,cells);
        return out;
    }

    @Test void coarsePreviewCannotDisplaceWavesOnTheReturningFinePage(@TempDir Path root) throws IOException {
        // The nine-visit bay. Partial 2x2 parents show one recorded child each.
        try(var store=new AtlasStore(root,16384,message->fail(message))) {
            String[] bay={
                    ".##########.",
                    "###########.",
                    "############",
                    "############",
                    "###########.",
                    "############",
                    "############",
                    "###########.",
                    "############",
                    "############",
                    "###########.",
                    "..#..#..#..."
            };
            for(int z=-5;z<=6;z++) for(int x=-5;x<=6;x++) {
                if(bay[z+5].charAt(x+5)=='.') continue;
                store.record(new AtlasSample((X>>4)+x,(Z>>4)+z,63,63,0,0,"minecraft:deep_cold_ocean",
                        0,0,0,0,0,0,0,0,0,0,AtlasSample.WATER));
            }
            var fine=store.view(X,Z,0);
            var coarse=store.view(X,Z,1);
            assertEquals(129,fine.size());
            assertEquals(36,coarse.size());
            var press=new AtlasPress();
            page(press,fine,0,384,0,false);
            var original=page(press,fine,0,384,0,true);
            assertEquals(4,Arrays.stream(original).filter(p->p==WAVE||p==RIPPLE).count());
            page(press,fine,-48,96,0,true);
            page(press,fine,48,96,0,true);
            page(press,fine,0,1536,0,false);
            page(press,coarse,0,1536,1,false);
            var preview=page(press,coarse,0,384,1,false);
            assertFalse(Arrays.equals(original,preview));
            page(press,fine,0,384,0,false);
            assertArrayEquals(original,page(press,fine,0,384,0,true));

            // Anchor reuse must still yield to revoked access at this same pose.
            page(press,coarse,0,384,1,false);
            assertTrue(Arrays.stream(page(press,List.of(),0,384,0,false)).allMatch(p->p==0));
        }
    }
}
