package org.realisticworldgen.client;

import java.util.List;
import java.util.concurrent.ForkJoinPool;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import static org.junit.jupiter.api.Assertions.*;

class MapAtlasSeamTests {
    private static AtlasSample sample(int x,int z) {
        return new AtlasSample(x,z,74,74,0xff158000,0xff198900,"minecraft:plains",.7f,.6f,0,0,0,0,0,0,0,0,0);
    }

    @Test void settledDetailAndHoverFollowPanAcrossBothSeams() {
        try(var pool=new ForkJoinPool(1)) {
            for(int x:new int[]{-8180,8180}) for(int z:new int[]{-8180,8180}) for(int span:new int[]{256,1024,1536,6144}) {
                int lod=MapCamera.levelFor(span);
                var points=pool.submit(()->AtlasReveal.window(List.of(),AtlasReveal.everything(),
                        1024,lod,x,z,true,MapAtlasSeamTests::sample)).join();
                assertEquals(4096,points.size());
                var c=new MapRaster.Camera(true,0,0,1,x,z,span,16384,63,MapRaster.Layer.RELIEF,
                        MapStyle.defaults(),lod,MapProjection.wrapped(16384));
                int[] terrain=WrappedMap.render(128,c,new MapRaster.Scene(points,List.of()));
                int[] empty=WrappedMap.render(128,c,new MapRaster.Scene(List.of(),List.of()));
                for(int px:new int[]{16,112}) for(int py:new int[]{16,112}) {
                    var world=WrappedMap.pick(128,c,px,py);
                    assertNotNull(MapInteraction.sample(points,16384,lod,world[0],world[1]));
                    assertNotEquals(empty[py*128+px],terrain[py*128+px]);
                }
            }
        }
    }
}
