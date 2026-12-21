package org.realisticworldgen.fabric;

import net.minecraft.nbt.NbtOps;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.*;
import org.realisticworldgen.planet.CaveRiverBackwaterFlowOwnership.*;
import org.realisticworldgen.planet.CaveRiverBackwaterRuntimeBoundary.Block;
import org.realisticworldgen.planet.CaveRiverBackwaterRuntimeBoundary.Status;
import org.realisticworldgen.planet.CaveRiverStages.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class BackwaterPartialRecessionTests {
    private static final Cell PARENT=new Cell(-1,61,0),LIP=new Cell(-1,61,-1);
    private static final List<Cell> LOWER=layer(60),UPPER=layer(61);
    private static List<Cell> layer(int y) {
        return List.of(new Cell(-2,y,0),new Cell(-1,y,0),new Cell(0,y,0),new Cell(1,y,0));
    }
    private static final Body BODY=new Body(7,9,9,12,1,0,0,2,
            List.of(new Stage(60,LOWER,1),new Stage(61,UPPER,1)),Set.of(-1L<<32,0L));
    private static final CaveRiverBackwaterState.Authority KEY=new CaveRiverBackwaterState.Authority(
            99,BODY.id(),CaveRiverBackwaterState.geometryFingerprint(BODY),123);

    private static final class World implements CaveRiverBackwaterRuntimeBoundary.LoadedChunk,
            CaveRiverBackwaterService.Outlets {
        final Set<Cell> water=new HashSet<>();
        final CaveRiverBackwaterMutationIndex edits=new CaveRiverBackwaterMutationIndex();
        final Graph graph;
        CaveRiverBackwaterSavedData data=new CaveRiverBackwaterSavedData();
        boolean missing=true,missingLip,failDrain,allMissing;
        int loadedChecks;
        int level=3;

        World() {
            water.addAll(LOWER);
            water.addAll(UPPER);
            graph=new Graph(water,List.of(new Edge(PARENT,LIP)));
            data.put(new CaveRiverBackwaterRuntimeBoundary.Runtime(
                    new CaveRiverBackwaterState.State(KEY,0,8,8,0,0),
                    new CaveRiverBackwaterOwnership.Snapshot(KEY,water,Set.of()),
                    Ledger.bind(BODY,graph,new Snapshot(KEY,Set.of(LIP),Set.of()))));
        }
        CaveRiverBackwaterService open() {
            return new CaveRiverBackwaterService(BODY,KEY,0,data,this,edits::watch,graph);
        }
        @Override public boolean loaded(int x,int z) {
            loadedChecks++;
            return !allMissing&&(!missing||x<0)&&(!missingLip||z>=0);
        }
        @Override public Block observe(Cell c) {
            assertTrue(loaded(c.x()>>4,c.z()>>4),"unloaded source read");
            return water.contains(c)?Block.SOURCE_WATER:Block.AIR;
        }
        @Override public boolean compareAndSet(Cell c,Block before,Block after) {
            assertEquals(before,observe(c));
            return after==Block.AIR?water.remove(c):water.add(c);
        }
        @Override public int flow(Cell c) {
            assertEquals(LIP,c);
            assertTrue(loaded(c.x()>>4,c.z()>>4));
            return level;
        }
        @Override public boolean changeFlow(Cell c,int expected,int next) {
            assertEquals(expected,flow(c));
            if(failDrain)return false;
            level=next;
            return true;
        }
    }

    @Test void loadedUpperSourcesAndLipDrainBeforeTheOtherChunkReturns() {
        var w=new World();
        try(var service=w.open()) {
            var first=service.advance(40,0);
            assertEquals(Status.UNLOADED,first.status());
            double storage=service.snapshot().reservoir().storage();
            assertTrue(storage>=4&&storage<8);
            assertEquals(3,first.writes(),"two upper sources and one flowing lip");
            assertEquals(0,w.level);
            assertEquals(Set.of(LOWER.get(0),LOWER.get(1),LOWER.get(2),LOWER.get(3),
                    UPPER.get(2),UPPER.get(3)),w.water);
            assertEquals(w.water,service.snapshot().ownership().generated());
            assertEquals(0,service.advance(80,0).writes());
        }
        var codec=CaveRiverBackwaterSavedData.CODEC;
        w.data=codec.parse(NbtOps.INSTANCE,codec.encodeStart(NbtOps.INSTANCE,w.data).getOrThrow()).getOrThrow();
        w.missing=false;
        try(var service=w.open()) {
            assertEquals(80,service.snapshot().reservoir().tick());
            assertEquals(2,service.advance(120,0).writes());
            assertEquals(Set.copyOf(LOWER),w.water);
        }
    }

    @Test void interruptedPartialDrainRollsBackBeforeRetryAndLeavesPlayerReplacement() {
        var w=new World();
        try(var service=w.open()) {
            Cell player=UPPER.getFirst();
            w.edits.changed(player);
            var saved=w.data.get(BODY.id());
            var prior=service.snapshot();
            w.failDrain=true;
            assertEquals(Status.FAILED_ROLLED_BACK,service.advance(40,0).status());
            assertSame(prior,service.snapshot());
            assertEquals(saved,w.data.get(BODY.id()));
            assertEquals(8,w.water.size());
            assertEquals(3,w.level);
            w.failDrain=false;
            assertEquals(2,service.advance(40,0).writes());
            assertTrue(w.water.contains(player));
            assertFalse(service.source(player));
            assertFalse(w.water.contains(PARENT));
        }
    }

    @Test void delayedOutletDrainsWithoutWaitingForADifferentMissingChunk() {
        var w=new World();
        w.missingLip=true;
        try(var service=w.open()) {
            Cell protectedLower=LOWER.getFirst();
            w.edits.changed(protectedLower);
            assertEquals(2,service.advance(40,0).writes());
            assertEquals(3,w.level);
            assertTrue(w.water.contains(protectedLower));
            assertFalse(service.source(protectedLower));
            w.missingLip=false;
            assertEquals(1,service.advance(80,0).writes());
            assertEquals(0,w.level);
            assertEquals(Status.UNLOADED,service.withdraw().status());
            assertTrue(w.water.contains(protectedLower));
            assertFalse(w.water.contains(LOWER.get(1)));
            assertEquals(80,service.snapshot().reservoir().tick());
        }
    }

    @Test void whollyAbsentBasinOnlyChecksAvailabilityAndPersistsTheClock() {
        var w=new World();
        w.allMissing=true;
        try(var service=w.open()) {
            assertEquals(Status.UNLOADED,service.advance(40,0).status());
            assertEquals(3,w.loadedChecks); // two source chunks and the outlet
            assertEquals(8,w.water.size());
            assertEquals(3,w.level);
            assertEquals(40,w.data.get(BODY.id()).reservoir().tick());
        }
    }

    @Test void temporaryWithdrawalCannotRefillOnlyOneChunk() {
        var w=new World();
        try(var service=w.open()) {
            assertEquals(Status.UNLOADED,service.withdraw().status());
            assertEquals(4,w.water.size());
            assertEquals(8,service.snapshot().reservoir().storage());
            assertEquals(0,service.advance(40,0).writes());
            assertEquals(4,w.water.size());
            assertTrue(w.water.stream().allMatch(c->c.x()>=0));
            w.missing=false;
            assertEquals(4,service.advance(80,0).writes());
            assertEquals(Set.copyOf(LOWER),w.water);
        }
    }

    @Test void reservoirWithoutOwnedSourcesCannotStartAPartialLayer() {
        var w=new World();
        w.water.clear();
        w.level=0;
        w.data=new CaveRiverBackwaterSavedData();
        w.data.put(new CaveRiverBackwaterRuntimeBoundary.Runtime(
                new CaveRiverBackwaterState.State(KEY,0,8,8,0,0),
                CaveRiverBackwaterOwnership.empty(BODY,KEY),
                Ledger.bind(BODY,w.graph,new Snapshot(KEY,Set.of(),Set.of()))));
        try(var service=w.open()) {
            assertEquals(Status.UNLOADED,service.advance(40,0).status());
            assertTrue(w.water.isEmpty());
            w.missing=false;
            assertEquals(4,service.advance(80,0).writes());
            assertEquals(Set.copyOf(LOWER),w.water);
        }
    }
}
