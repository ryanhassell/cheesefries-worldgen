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

    @Test void warmChunkCleanupDoesNotOvertakeTheLiveRetreatAtTheSeam() {
        long west=ChunkPos.pack(99,-60),east=ChunkPos.pack(100,-60);
        var keys=java.util.List.of(west,east);
        var sweep=new LoadedSnowChunkScheduler();
        sweep.sync(keys);
        keys.forEach(sweep::markCatchupComplete);
        var visits=new SurfaceWeatherThawService.Visits();
        var budget=new ProjectionBudget();
        // Two sent chunks in one model cell. A partial thaw leaves a patchy last layer.
        var surface=new BlockPos[512];
        int[] depth=new int[512],target=new int[512];
        long fingerprint=-7389926334755230598L;
        for(int i=0;i<512;i++) {
            surface[i]=new BlockPos(1584+i%32,80,-960+i/32);
            long key=surface[i].asLong();
            depth[i]=SurfaceStormSnowVisualPolicy.weatherLayers(.35,key,fingerprint);
            target[i]=SurfaceStormSnowVisualPolicy.weatherLayers(.055,key,fingerprint);
        }
        assertTrue(Arrays.stream(depth).min().orElseThrow()>=2);
        assertTrue(Arrays.stream(target).sum()>0&&Arrays.stream(target).sum()<512);
        for(int tick=0;tick<40;tick++) {
            budget.reset(tick);
            int work=budget.claimNormal(64);
            sweep.visit(work,null,()->true,column->{
                int j=column.localIndex();
                int i=(j>>>4)*32+(j&15)+(column.chunkKey()==east?16:0);
                depth[i]=accumulationTarget(depth[i],target[i],false);
            });
            int[] afterProjection=depth.clone();
            long now=tick;
            visits.tick(keys,(cx,cz,generated)->{
                Predicate<BlockPos> live=budget.sweeps(sweep,ChunkPos.pack(cx,cz),now)?p->p.getY()==80:null;
                for(int i=0;i<surface.length;i++) {
                    var pos=surface[i];
                    if((pos.getX()>>4)==cx&&depth[i]>0
                            &&SurfaceWeatherThawService.retireMarked(false,target[i]==0,pos,live))depth[i]=0;
                }
                return false;
            });
            assertArrayEquals(afterProjection,depth,"a chunk visit cleared cover ahead of the live sweep");
        }
        assertArrayEquals(target,depth);
    }

    @Test void onlyAnActiveSweepProtectsItsExactCurrentMarkers() {
        long key=ChunkPos.pack(-1,0);
        var scheduler=new LoadedSnowChunkScheduler();
        scheduler.sync(java.util.List.of(key));
        var budget=new ProjectionBudget();
        budget.reset(10);
        assertTrue(budget.claimSend(256));
        scheduler.markCatchupComplete(key);
        assertFalse(budget.sweeps(scheduler,key,10),"pre-send alone");
        assertTrue(budget.claimNormal(128)>0);
        assertTrue(budget.sweeps(scheduler,key,10));
        assertFalse(budget.sweeps(scheduler,key,11),"last tick");
        scheduler.forget(key);
        assertFalse(budget.sweeps(scheduler,key,10),"unloaded");
        scheduler.sync(java.util.List.of(key));
        assertFalse(budget.sweeps(scheduler,key,10),"catch-up");
        var p=new BlockPos(-1,80,0);
        assertFalse(SurfaceWeatherThawService.retireMarked(false,true,p,p::equals));
        assertTrue(SurfaceWeatherThawService.retireMarked(false,true,p,p.above()::equals),"buried");
        assertTrue(SurfaceWeatherThawService.retireMarked(false,true,p,null),"outside the sweep");
        Predicate<BlockPos> unexpected=pos->fail("unnecessary column lookup");
        assertFalse(SurfaceWeatherThawService.retireMarked(false,false,p,unexpected));
        assertTrue(SurfaceWeatherThawService.retireMarked(true,false,p,unexpected));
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
