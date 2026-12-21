package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetGrid;

import java.util.LinkedHashSet;

import static org.junit.jupiter.api.Assertions.*;

class SnowNeighbourGateTests {
    @Test void theDrySideOfABorderStillReceivesTheSnowBlendedOntoIt() {
        check(PlanetConfig.Topology.BOUNDED,0);
        check(PlanetConfig.Topology.BOUNDED,-64);
        check(PlanetConfig.Topology.WRAPPED,-8192);
    }

    private static void check(PlanetConfig.Topology topology,int x0) {
        var grid=new PlanetGrid(new PlanetConfig(16384,256,32,.70,1,.45,63,topology,true));
        int snowy=grid.cellAt(x0-1,16);
        for(int minX=x0;minX<=x0+32;minX+=16) {
            var own=new LinkedHashSet<Integer>();
            int eligible=0;
            for(int z=16;z<32;z++)for(int x=minX;x<minX+16;x++) {
                own.add(grid.cellAt(x,z));
                long packed=((long)x&0x3ffffffL)<<38|((long)z&0x3ffffffL)<<12|80;
                int layers=SnowDepthField.weatherLayers(grid,x,z,packed,847,c->c==snowy?.32:0);
                if(layers>0)eligible++;
            }
            assertFalse(own.contains(snowy));
            assertEquals(minX<x0+32,eligible>0);
            var neighbours=SurfaceSnowProjectionService.blendNeighbours(grid,minX,16,own);
            assertEquals(eligible>0,SurfaceSnowProjectionService.needsNeighbourSnow(
                    own.stream().mapToInt(Integer::intValue).toArray(),neighbours,c->true,c->c==snowy?.32:0));
        }
    }

    @Test void inactiveChunksDoNotReadNeighbourPacksOrClaimProjectionWork() {
        assertFalse(SurfaceSnowProjectionService.needsNeighbourSnow(new int[]{1},new int[]{2},
                c->false,c->fail("clear weather should skip the pack lookup")));
        assertFalse(SurfaceSnowProjectionService.needsNeighbourSnow(new int[]{1},new int[0],
                c->fail("no neighbours"),c->fail("no pack needed")));
    }

    @Test void aSecondGrowingCellCountsButMissingOrDryPacksDoNot() {
        int[] cells={5,6},neighbours={4,7};
        assertFalse(SurfaceSnowProjectionService.needsNeighbourSnow(cells,neighbours,c->true,
                c->c==4?SnowDepthField.UNAVAILABLE:0));
        assertTrue(SurfaceSnowProjectionService.needsNeighbourSnow(cells,neighbours,c->c==6,
                c->c==4?SnowDepthField.UNAVAILABLE:.1));
    }
}
