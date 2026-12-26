package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.SurfaceSnowProjectionService.*;

class MarkedSnowRetreatTests {
    @Test void markerMaintenanceMustNotPunchHolesAheadOfTheSnowline() {
        int[] seen=SnowlineSweepTests.targets(1337),bare=new int[seen.length];
        int initial=Arrays.stream(seen).sum(),peak=0;
        var scheduler=SnowlineSweepTests.live();
        // A 16-chunk loaded view gets 16 marker visits per tick. Stop the time-limited
        // live sweep after one turn per chunk. All markers here are on the open surface.
        var markers=new SurfaceSnowMarkerSavedData();
        var initialBatch=new SurfaceSnowMarkerBatch(java.util.Map.of());
        for(int i=0;i<seen.length;i++)if(seen[i]>0)initialBatch.put(cell(i),1,position(i),seen[i]);
        markers.set(new SurfaceSnowMarkerSavedData.State(847,initialBatch.finish()));
        for(int tick=0;tick<340;tick++) {
            var batch=new SurfaceSnowMarkerBatch(markers.state().cells());
            int[] before=seen.clone();
            for(int z=-2;z<2;z++)for(int x=-2;x<2;x++) {
                var marked=markers.inChunk(x,z);
                if(marked.isEmpty())continue;
                int index=keyedMaintenanceIndex(tick,marked.size(),ChunkPos.pack(x,z)^0xbb67ae8584caa73bL);
                var pos=BlockPos.of(marked.get(index).position());
                int i=(pos.getZ()+32)*64+pos.getX()+32;
                if(!deferSurfaceMelt(p->p.getY()==80,pos,true,seen[i],0))seen[i]=0;
            }
            SnowlineSweepTests.sweep(scheduler,seen,bare,1,false);
            for(int i=0;i<seen.length;i++)if(before[i]!=seen[i])batch.remove(cell(i),position(i));
            if(batch.changed())markers.applyChanges(847,batch.changes());
            peak=Math.max(peak,SnowlineSweepTests.checks(seen));
            if(tick==159) {
                int left=Arrays.stream(seen).sum();
                assertTrue(left>initial/3&&left<2*initial/3,"surface should be halfway through its sweep");
            }
        }
        assertTrue(100*peak<63*63,"alternating diagonals in the 64 by 64 view: "+peak);
        assertArrayEquals(bare,seen);
        assertTrue(markers.state().cells().isEmpty());
        SnowlineSweepTests.sweep(scheduler,seen,SnowlineSweepTests.targets(1337),680,true);
        assertArrayEquals(SnowlineSweepTests.targets(1337),seen);
    }

    private static int cell(int i) {return (i/64<32?0:2)+(i%64<32?0:1);}
    private static long position(int i) {return BlockPos.asLong(i%64-32,80,i/64-32);}

    @Test void enteringTheViewDoesNotGuaranteeALiveSurfaceSweep() {
        var scheduler=new LoadedSnowChunkScheduler();
        var pos=new BlockPos(-1,80,0);
        long west=ChunkPos.pack(-1,0),east=ChunkPos.pack(0,0);
        scheduler.markCatchupComplete(east);
        for(int pass=0;pass<3;pass++) {
            scheduler.sync(java.util.List.of(west,east));
            assertTrue(scheduler.hasLiveSweep(east));
            assertFalse(scheduler.hasLiveSweep(west));
            var turns=scheduler.next(128);
            assertTrue(turns.stream().anyMatch(c->c.chunkKey()==west));
            assertTrue(turns.stream().filter(c->c.chunkKey()==west).allMatch(LoadedSnowChunkScheduler.Column::catchup));
            Predicate<BlockPos> surface=pos::equals;
            assertFalse(deferSurfaceMelt(scheduler.hasLiveSweep(west)?surface:null,pos,true,1,0));
            scheduler.sync(java.util.List.of(east));
        }
        scheduler.sync(java.util.List.of(west));
        scheduler.next(255);
        assertFalse(scheduler.hasLiveSweep(west));
        scheduler.next(1);
        assertTrue(scheduler.hasLiveSweep(west));
        scheduler.forget(west);
        assertFalse(scheduler.hasLiveSweep(west));
    }

    @Test void onlyMeltOfTheExactLiveSurfaceWaitsForItsSweep() {
        var pos=new BlockPos(-1,80,16);
        assertTrue(deferSurfaceMelt(pos::equals,pos,true,4,3));
        assertFalse(deferSurfaceMelt(pos.above()::equals,pos,true,1,0),"buried under a roof");
        assertFalse(deferSurfaceMelt(null,pos,true,1,0),"normal sweep and pre-send");
        Predicate<BlockPos> unexpected=p->fail("do not query the surface");
        assertFalse(deferSurfaceMelt(unexpected,pos,false,1,0),"player replacement");
        assertFalse(deferSurfaceMelt(unexpected,pos,true,1,1));
        assertFalse(deferSurfaceMelt(unexpected,pos,true,1,2));
    }
}
