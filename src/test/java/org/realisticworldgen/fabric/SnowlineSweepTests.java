package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetGrid;

import java.util.ArrayList;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class SnowlineSweepTests {
    static final int SIDE=64;
    private static int index(LoadedSnowChunkScheduler.Column c) {
        int x=ChunkPos.getX(c.chunkKey())*16+(c.localIndex()&15);
        int z=ChunkPos.getZ(c.chunkKey())*16+(c.localIndex()>>>4);
        return (z+32)*SIDE+x+32;
    }

    // Four by four already sent chunks straddling a 64-block model-cell boundary.
    // A 12 cm pack on the cold side tapers to bare ground. One layer at most.
    static int[] targets(long salt) {
        var grid=new PlanetGrid(new PlanetConfig(16384,256,32,.70,1,.45,63,PlanetConfig.Topology.BOUNDED,true));
        int west=grid.x(grid.cellAt(-1,0));
        int[] target=new int[SIDE*SIDE];
        for(int z=-32;z<32;z++)for(int x=-32;x<32;x++)
            target[(z+32)*SIDE+x+32]=SnowDepthField.weatherLayers(grid,x,z,BlockPos.asLong(x,80,z),
                    salt,c->grid.x(c)==west?.12:0);
        return target;
    }

    static int checks(int[] layers) {
        int count=0;
        for(int i=0;i<layers.length-SIDE;i++)if(i%SIDE!=SIDE-1&&layers[i]!=layers[i+1]
                &&layers[i]==layers[i+SIDE+1]&&layers[i+1]==layers[i+SIDE])count++;
        return count;
    }

    static LoadedSnowChunkScheduler live() {
        var scheduler=new LoadedSnowChunkScheduler();
        var keys=new ArrayList<Long>();
        for(int z=-2;z<2;z++)for(int x=-2;x<2;x++)keys.add(ChunkPos.pack(x,z));
        scheduler.sync(keys);
        keys.forEach(scheduler::markCatchupComplete);
        return scheduler;
    }

    static void sweep(LoadedSnowChunkScheduler scheduler,int[] seen,int[] target,int rounds,boolean snowing) {
        for(int round=0;round<rounds;round++)
            scheduler.visit(16,c->SurfaceSnowProjectionService.looseCoverRank(seen[index(c)],true),()->true,c->{
                int i=index(c);
                int next=SurfaceSnowProjectionService.accumulationTarget(seen[i],target[i],false);
                seen[i]=SurfaceSnowProjectionService.gatedTarget(seen[i],next,snowing);
            });
    }

    @Test void advancingSnowDoesNotLeaveDiagonalChecksWhenGrowthStops() {
        int[] target=targets(847),seen=new int[target.length];
        var scheduler=live();
        sweep(scheduler,seen,target,160,true);
        assertPartialCoverage(seen,Arrays.stream(target).sum());
        int[] atStop=seen.clone();
        sweep(scheduler,seen,target,360,false);
        assertArrayEquals(atStop,seen);
        assertSparseChecks(seen);
        sweep(scheduler,seen,target,680,true);
        assertArrayEquals(target,seen);
    }

    @Test void retreatingSnowStaysInPatchesAndTheSweepStillReachesEveryColumn() {
        int[] seen=targets(1337),bare=new int[seen.length];
        var scheduler=live();
        int initial=Arrays.stream(seen).sum();
        sweep(scheduler,seen,bare,160,false);
        assertPartialCoverage(seen,initial);
        assertSparseChecks(seen);
        sweep(scheduler,seen,bare,184,false);
        assertArrayEquals(bare,seen);
    }

    private static void assertPartialCoverage(int[] seen,int full) {
        int covered=Arrays.stream(seen).sum();
        assertTrue(full>0&&covered>full/3&&covered<2*full/3,"expected a mid-sweep snowline");
    }

    private static void assertSparseChecks(int[] seen) {
        // Less than one percent of the 2x2 windows should be alternating diagonals.
        assertTrue(100*checks(seen)<(SIDE-1)*(SIDE-1),"alternating squares: "+checks(seen));
    }
}
