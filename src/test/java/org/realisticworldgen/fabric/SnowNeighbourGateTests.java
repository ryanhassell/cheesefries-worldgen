package org.realisticworldgen.fabric;

import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetGrid;

import java.util.LinkedHashSet;
import java.util.List;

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

    @Test void aSparseViewRetainsTheGradientAlongItsLastLoadedRow() {
        var grid=new PlanetGrid(PlanetConfig.Size.VERY_LARGE.config());
        var inventory=new LoadedSnowChunks.Inventory();
        for(int z=57;z<=63;z++)for(int x=-67;x<=-61;x++)inventory.add(ChunkPos.pack(x,z));
        var active=new LinkedHashSet<Integer>();
        for(long key:inventory.snapshot(1,3,List.of(new ChunkPos(-64,60))))
            for(int c:SurfaceSnowService.chunkCells(ChunkPos.getX(key),ChunkPos.getZ(key),grid::cellAt))active.add(c);
        assertEquals(2,active.size());
        int west=grid.cellAt(-1025,1008);
        for(int x=-1026;x<=-1023;x++) {
            double expected=.32*(1-(x+.5+1536)/1024);
            double depth=SnowDepthField.blend(grid,x+.5,1008.5,
                    c->!active.contains(c)?SnowDepthField.UNAVAILABLE:c==west?.32:0);
            assertEquals(expected,depth,1e-12,"x="+x);
        }
    }

    @Test void missingSnowIsDistinctFromAnObservedZeroAndNeverCreatesAnOwner() {
        var grid=new PlanetGrid(PlanetConfig.Size.SMALL.config());
        int nw=grid.cellAt(-1,-1),se=grid.cellAt(0,0);
        assertEquals(.1,SnowDepthField.blend(grid,0,0,c->c==nw?.4:0),1e-12);
        assertEquals(.4/3,SnowDepthField.blend(grid,0,0,
                c->c==nw?.4:c==grid.cellAt(0,-1)?SnowDepthField.UNAVAILABLE:0),1e-12);
        assertTrue(Double.isNaN(SnowDepthField.blend(grid,0,0,c->c==se?SnowDepthField.UNAVAILABLE:.4)));
        assertEquals(.4,SnowDepthField.blend(grid,0,0,c->c==se?.4:SnowDepthField.UNAVAILABLE),1e-12);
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
