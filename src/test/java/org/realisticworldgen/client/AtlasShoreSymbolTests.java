package org.realisticworldgen.client;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import static org.junit.jupiter.api.Assertions.*;

class AtlasShoreSymbolTests {
    private static final long WEST=0x0f0f0f0f0f0f0f0fL;

    private static MapRaster.Camera camera() {
        return new MapRaster.Camera(true,0,0,1,8,8,64,16384,63,MapRaster.Layer.RELIEF,
                MapStyle.defaults(),0,MapProjection.bounded(16384));
    }

    private static MapRaster.Scene shore(String biome,int flags) {
        var sample=new AtlasSample(0,0,64,64,0,0,biome,0,0,0,0,0,0,0,0,0,0,flags).publicView();
        return new MapRaster.Scene(List.of(new AtlasStore.Cell(sample,1)),List.of());
    }

    @Test void measuredWaterUsesTheBiomeWaterRuleEvenWhenTheCentreWasDry() {
        // At one pixel per block only [24,40) on both axes has been surveyed.
        var local=Map.of(0L,new AtlasShores.Mask(WEST,0x0303030303030303L));
        for(String biome:List.of("minecraft:stony_shore","minecraft:ice_spikes","minecraft:badlands",
                "minecraft:mushroom_fields","minecraft:birch_forest","realistic_worldgen:block_field",
                "realistic_worldgen:glacial_flour_lakes","realistic_worldgen:clear_river")) {
            var scene=shore(biome,0);
            int dry=AtlasInk.survey(64,camera(),scene)[32*64+32]&255;
            int water=AtlasInk.survey(64,camera(),shore(biome,AtlasSample.WATER))[32*64+32]&255;
            var ink=AtlasInk.survey(64,camera(),scene,local);
            for(int y=0;y<64;y++) for(int x=0;x<64;x++) {
                int expected=x<24||x>=40||y<24||y>=40?0:x<28?water|AtlasInk.FROZEN:x<32?water:dry;
                assertEquals(expected,ink[y*64+x]&255,biome);
            }
        }
    }

    @Test void aRiverOrFrozenLakeDoesNotReclassifyItsMeasuredDryBank() {
        var c=camera();
        int n=128;
        for(String biome:List.of("minecraft:snowy_taiga","minecraft:forest","minecraft:snowy_plains",
                "minecraft:plains","minecraft:stony_shore","minecraft:swamp","realistic_worldgen:clear_river")) {
            for(long ice:new long[]{WEST,0L}) {
                var local=Map.of(0L,new AtlasShores.Mask(WEST,ice));
                // Same biome and measured columns, with or without a coarse water flag.
                var reference=AtlasInk.survey(n,c,shore(biome,0),local);
                for(int flag:new int[]{AtlasSample.RIVER,AtlasSample.LAKE,AtlasSample.WATER}) {
                    var scene=shore(biome,flag|(ice==0?0:AtlasSample.SNOW));
                    var actual=AtlasInk.survey(n,c,scene,local);
                    assertArrayEquals(reference,actual,biome+" flag "+flag+" ice "+ice);
                    var distant=AtlasInk.survey(n,c,scene);
                    assertTrue(AtlasPress.wet(distant[64*n+72]),"Keep the survey when local readings are absent");
                }
            }
        }
    }

    @Test void rockyBankStillPrintsButNoRockIsAnchoredInTheFrozenOrOpenBay() {
        int n=512,tag=0xff4b3023;
        int[] landforms=new int[128*16];
        landforms[8*128+6*16+8]=tag; // Centre of the stony shore stamp (39).
        for(long ice:new long[]{WEST,0L}) {
            var scene=shore("minecraft:stony_shore",ice==0?0:AtlasSample.SNOW);
            var mask=AtlasInk.survey(n,camera(),scene,Map.of(0L,new AtlasShores.Mask(WEST,ice)));
            int[] pixels=new int[n*n];
            new AtlasPress(null,null,landforms).print(n,camera(),mask,pixels,null,null,null,null,
                    true,scene.markers(),scene.points());
            int count=0;
            for(int p=0;p<pixels.length;p++) if(pixels[p]==tag) {
                assertEquals(39,mask[p]&255,"rock on measured water");
                count++;
            }
            assertTrue(count>0,"missing dry bank");
        }
    }
}
