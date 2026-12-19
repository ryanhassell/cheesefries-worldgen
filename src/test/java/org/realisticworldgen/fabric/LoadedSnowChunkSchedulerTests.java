package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class LoadedSnowChunkSchedulerTests {
    @Test void sameViewReusesItsSnapshotAndUnloadingCannotReviveOldCursors() {
        var inventory=new LoadedSnowChunks.Inventory();
        var pos=new net.minecraft.world.level.ChunkPos(4,8);
        var players=List.of(pos);inventory.add(pos.pack());
        var initial=inventory.snapshot(1,1,players);
        assertEquals(List.of(pos.pack()),initial);
        assertSame(initial,inventory.snapshot(2,1,players));
        inventory.add(new net.minecraft.world.level.ChunkPos(77,77).pack());
        assertSame(initial,inventory.snapshot(3,1,players));
        inventory.remove(pos.pack());
        assertSame(initial,inventory.snapshot(3,1,players));
        assertTrue(inventory.snapshot(4,1,players).isEmpty());
        inventory.add(pos.pack());
        assertEquals(initial,inventory.snapshot(5,1,players));
        assertTrue(inventory.snapshot(6,1,List.of(new net.minecraft.world.level.ChunkPos(9,8))).isEmpty());
        var scheduler=new LoadedSnowChunkScheduler();
        scheduler.syncSnapshot(initial);scheduler.markCatchupComplete(pos.pack());
        scheduler.syncSnapshot(initial);assertFalse(scheduler.hasCatchup());
        scheduler.forget(pos.pack());scheduler.syncSnapshot(initial);assertTrue(scheduler.hasCatchup());
    }

    @Test void aPausedSweepNeverConsumesTheDeferredColumns() {
        var expected=new LoadedSnowChunkScheduler();var actual=new LoadedSnowChunkScheduler();
        for(var s:List.of(expected,actual))s.sync(List.of(3L,4L));
        var seen=new ArrayList<LoadedSnowChunkScheduler.Column>();
        actual.visit(96,null,()->seen.size()<17,seen::add);
        assertEquals(17,seen.size());seen.addAll(actual.next(79));
        assertEquals(expected.next(96),seen);
    }

    @Test void dryChunksSkipDiscoveryAndWetOnesKeepTheirTurn() {
        int[] calls={0};var wet=new HashSet<Integer>();
        var sweep=new SurfaceSnowProjectionService.Sweep(k->{calls[0]++;return k==4;});
        var scheduler=new LoadedSnowChunkScheduler();
        scheduler.sync(List.of(3L,4L));scheduler.markCatchupComplete(3L);scheduler.markCatchupComplete(4L);
        scheduler.visit(1024,null,()->true,c->{if(sweep.needs(c.chunkKey())) {
            assertEquals(4L,c.chunkKey());wet.add(c.localIndex());
        }});
        assertEquals(2,calls[0]);assertEquals(256,wet.size());
        assertTrue(new SurfaceSnowProjectionService.Sweep(k->true).needs(3L));
    }

    @Test void dryGroundCannotHideSnowBlendedFromAcrossTheBorder() {
        var grid=new org.realisticworldgen.planet.PlanetGrid(org.realisticworldgen.planet.PlanetConfig.Size.SMALL.config());
        var own=new HashSet<Integer>();
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)own.add(grid.cellAt(x,z));
        var adjacent=SurfaceSnowProjectionService.blendNeighbours(grid,0,0,own);
        assertTrue(adjacent.length>0);
        for(int n:adjacent)assertFalse(own.contains(n));
        var all=new HashSet<>(own);for(int n:adjacent)all.add(n);
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)
            SnowDepthField.blend(grid,x+.5,z+.5,c->{assertTrue(all.contains(c));return 1;});
    }

    @Test void everyChunkColumnIsVisitedOnceDuringItsCatchupPermutation() {
        var scheduler=new LoadedSnowChunkScheduler();scheduler.sync(List.of(11L,29L,47L));
        var seen=new HashMap<Long,HashSet<Integer>>();int guard=0;
        while(scheduler.hasCatchup()&&guard++<20)for(var column:scheduler.next(128))if(column.catchup())
            assertTrue(seen.computeIfAbsent(column.chunkKey(),ignored->new HashSet<>()).add(column.localIndex()));
        assertFalse(scheduler.hasCatchup());assertTrue(guard<20);assertEquals(3,seen.size());
        for(var columns:seen.values())assertEquals(256,columns.size());
    }

    @Test void completedChunksMayDeepenWithoutWaitingForAnUnrelatedGlobalBlanketEpoch() {
        var scheduler=new LoadedSnowChunkScheduler();scheduler.sync(List.of(1L,2L,3L));
        var work=scheduler.next(3*256);
        assertTrue(work.stream().anyMatch(column->!column.catchup()),
                "a completed chunk joins live work immediately rather than waiting for every peer");
        assertTrue(scheduler.hasCatchup(),"another shuffled peer can still be finishing its first permutation");
    }

    @Test void liveScatterMixesFreshBareCandidatesWithEarlyRevisits() {
        var scheduler=new LoadedSnowChunkScheduler();scheduler.sync(List.of(21L));scheduler.next(256);
        var first=new HashSet<Integer>();var work=scheduler.next(32);
        for(var column:work){assertFalse(column.catchup());first.add(column.localIndex());}
        assertTrue(first.size()<work.size(),"some settled patches deepen before a strict blanket-first sweep ends");
        assertTrue(first.size()>=work.size()*LoadedSnowChunkScheduler.LIVE_FRESH_SLOTS
                        /LoadedSnowChunkScheduler.LIVE_TOTAL_SLOTS,
                "fresh/bare candidates retain the loose majority preference");

        var covered=new HashSet<>(first);int guard=0;
        while(covered.size()<256&&guard++<20)for(var column:scheduler.next(32))covered.add(column.localIndex());
        assertEquals(256,covered.size(),"early revisits cannot starve any column");
    }

    @Test void preSendCompletionSkipsRedundantCatchupBeforeOrAfterEnrollment() {
        var before=new LoadedSnowChunkScheduler();before.markCatchupComplete(7);before.sync(List.of(7L));
        assertFalse(before.next(1).getFirst().catchup());

        var partial=new LoadedSnowChunkScheduler();partial.sync(List.of(5L));partial.next(80);
        partial.markCatchupComplete(5);assertFalse(partial.hasCatchup());
        var live=partial.next(1).getFirst();assertFalse(live.catchup());
        assertEquals(LoadedSnowChunkScheduler.permutedLocalIndex(5,1,0),live.localIndex());
    }

    @Test void unloadForgetsAPreEnrollmentSendMarker() {
        var scheduler=new LoadedSnowChunkScheduler();scheduler.markCatchupComplete(9);scheduler.forget(9);
        scheduler.sync(List.of(9L));assertTrue(scheduler.next(1).getFirst().catchup());
    }

    @Test void feistelColumnOrderIsChangingNonAffineAndBijective() {
        for(long chunk:new long[]{3,4,-9})for(long epoch:new long[]{0,1,17}) {
            var seen=new HashSet<Integer>();var deltas=new HashSet<Integer>();int prior=-1;
            for(int sequence=0;sequence<256;sequence++) {
                int local=LoadedSnowChunkScheduler.permutedLocalIndex(chunk,epoch,sequence);
                assertTrue(seen.add(local));if(prior>=0)deltas.add((local-prior)&255);prior=local;
            }
            assertEquals(256,seen.size());assertTrue(deltas.size()>16,"prefixes must not follow one affine diagonal");
        }
        var epoch0=new ArrayList<Integer>();var epoch1=new ArrayList<Integer>();
        for(int sequence=0;sequence<256;sequence++) {
            epoch0.add(LoadedSnowChunkScheduler.permutedLocalIndex(3,0,sequence));
            epoch1.add(LoadedSnowChunkScheduler.permutedLocalIndex(3,1,sequence));
        }
        assertNotEquals(epoch0,epoch1);
    }

    @Test void chunkRoundsAreDeterministicallyShuffledAndChangeOrder() {
        var keys=new ArrayList<Long>();for(long key=0;key<16;key++)keys.add(key);
        var first=new LoadedSnowChunkScheduler();var second=new LoadedSnowChunkScheduler();
        first.sync(keys);second.sync(List.copyOf(keys));
        var firstRound=first.next(16).stream().map(LoadedSnowChunkScheduler.Column::chunkKey).toList();
        var copyRound=second.next(16).stream().map(LoadedSnowChunkScheduler.Column::chunkKey).toList();
        assertEquals(firstRound,copyRound);assertNotEquals(keys,firstRound);
        var nextRound=first.next(16).stream().map(LoadedSnowChunkScheduler.Column::chunkKey).toList();
        assertNotEquals(firstRound,nextRound);
        assertEquals(new HashSet<>(keys),new HashSet<>(firstRound));
        assertEquals(new HashSet<>(keys),new HashSet<>(nextRound));
    }

    @Test void boundedPreferenceChoosesBareCandidatesButCannotStarveAThickerOne() {
        long chunk=13;int delayed=LoadedSnowChunkScheduler.permutedLocalIndex(chunk,0,0);
        var scheduler=new LoadedSnowChunkScheduler();scheduler.sync(List.of(chunk));
        int emittedAt=-1;
        for(int selection=1;selection<=LoadedSnowChunkScheduler.MAX_PREFERENCE_SKIPS+2;selection++) {
            var chosen=scheduler.next(1,candidate->candidate.localIndex()==delayed?100:0).getFirst();
            if(chosen.localIndex()==delayed){emittedAt=selection;break;}
        }
        assertTrue(emittedAt>1,"the loose rank should prefer another candidate first");
        assertTrue(emittedAt<=LoadedSnowChunkScheduler.MAX_PREFERENCE_SKIPS+1,
                "skip aging gives every candidate a finite turn");
    }

    @Test void newlyLoadedCatchupGetsPriorityWithoutStarvingEstablishedChunks() {
        var scheduler=new LoadedSnowChunkScheduler();scheduler.sync(List.of(1L));scheduler.next(256);
        scheduler.sync(List.of(1L,2L,3L));var work=scheduler.next(400);
        long catchup=work.stream().filter(LoadedSnowChunkScheduler.Column::catchup).count();
        assertEquals(300,catchup);assertEquals(100,work.size()-catchup);
        assertTrue(work.stream().filter(c->!c.catchup()).allMatch(c->c.chunkKey()==1));
    }

    @Test void unloadAndReentryRestartCatchupWithoutRetainingStaleQueueEntries() {
        var scheduler=new LoadedSnowChunkScheduler();scheduler.sync(List.of(5L));scheduler.next(80);
        scheduler.sync(List.of());assertEquals(0,scheduler.activeChunks());assertTrue(scheduler.next(10).isEmpty());
        scheduler.sync(List.of(5L));var restarted=scheduler.next(1).getFirst();
        assertTrue(restarted.catchup());
        assertEquals(LoadedSnowChunkScheduler.permutedLocalIndex(5,0,0),restarted.localIndex());
    }

    @Test void adaptiveBudgetTargetsAFullSweepAndRemainsHardBounded() {
        assertEquals(0,LoadedSnowChunkScheduler.budgetForChunks(0));
        assertEquals(128,LoadedSnowChunkScheduler.budgetForChunks(1));
        int ordinary=LoadedSnowChunkScheduler.budgetForChunks(625);
        assertTrue((long)ordinary*LoadedSnowChunkScheduler.TARGET_SWEEP_TICKS>=625L*256);
        assertEquals(1536,LoadedSnowChunkScheduler.budgetForChunks(10_000));
        assertThrows(IllegalArgumentException.class,()->LoadedSnowChunkScheduler.budgetForChunks(-1));
    }

    @Test void discoveryBudgetCompletesAnOrdinaryViewWithinItsTargetSweep() {
        var scheduler=new LoadedSnowChunkScheduler();var chunks=new ArrayList<Long>();
        for(long chunk=0;chunk<81;chunk++)chunks.add(chunk);
        scheduler.sync(chunks);int scheduled=0;
        for(int tick=0;tick<LoadedSnowChunkScheduler.TARGET_SWEEP_TICKS;tick++)
            scheduled+=(int)scheduler.next(LoadedSnowChunkScheduler.budgetForChunks(chunks.size())).stream()
                    .filter(LoadedSnowChunkScheduler.Column::catchup).count();
        assertEquals(81*256,scheduled);assertFalse(scheduler.hasCatchup());
    }

    @Test void effectiveViewIncludesItsLoadedSquareEdgeWithoutOverflow() {
        assertTrue(LoadedSnowChunks.withinView(12,-12,0,0,12));
        assertFalse(LoadedSnowChunks.withinView(13,0,0,0,12));
        assertTrue(LoadedSnowChunks.withinView(Integer.MAX_VALUE,Integer.MIN_VALUE,
                Integer.MAX_VALUE,Integer.MIN_VALUE,0));
        assertFalse(LoadedSnowChunks.withinView(Integer.MAX_VALUE,0,Integer.MIN_VALUE,0,Integer.MAX_VALUE));
    }

    @Test void aChunkSentBeforeItsCellWasReadyIsSweptAgainAfterItsCatchupPermutation() {
        // The send gate can fail open: the chunk goes out unprojected and its catch-up is never marked complete. The scheduler
        // still finishes the permutation and then keeps visiting every column in live rounds, so snow that becomes
        // available later is projected without the chunk having to be reloaded.
        var scheduler=new LoadedSnowChunkScheduler();scheduler.sync(List.of(5L));
        for(int drained=0;drained<256;)drained+=scheduler.next(256).size();
        var rounds=new ArrayList<HashSet<Integer>>();
        for(int round=0;round<3;round++) {
            var seen=new HashSet<Integer>();
            for(int guard=0;guard<40&&seen.size()<256;guard++)for(var column:scheduler.next(256)) {
                assertFalse(column.catchup());seen.add(column.localIndex());}
            rounds.add(seen);
        }
        for(var seen:rounds)assertEquals(256,seen.size(),"every column is revisited, round after round");
    }
}
