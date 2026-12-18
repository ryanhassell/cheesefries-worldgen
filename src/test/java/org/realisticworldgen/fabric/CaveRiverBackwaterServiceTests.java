package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.*;
import org.realisticworldgen.planet.atmosphere.CellPrecipitation;
import org.realisticworldgen.planet.atmosphere.LedgerDay;
import org.realisticworldgen.planet.atmosphere.LedgerSlice;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;
import org.realisticworldgen.planet.CaveRiverBackwaterRuntimeBoundary.Block;
import org.realisticworldgen.planet.CaveRiverBackwaterRuntimeBoundary.Status;
import org.realisticworldgen.planet.CaveRiverStages.Cell;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class CaveRiverBackwaterServiceTests {
    private static final class Fixture {
        static final PlanetModel MODEL=new PlanetModel(847,PlanetConfig.Size.SMALL.config());
        static final CaveRiverStages.Body BODY=CaveRiverStages.of(MODEL).bodiesInTiles(0,5,13,5,13).stream()
                .filter(b->b.id()==-3091834599024534634L).findFirst().orElseThrow();
        static final CaveRiverBackwaterState.Authority KEY=CaveRiverBackwaterState.authority(MODEL,BODY,33);
    }
    private static final class World implements CaveRiverBackwaterRuntimeBoundary.LoadedChunk,CaveRiverBackwaterService.Outlets {
        final Map<Cell,Integer> levels=new HashMap<>();
        boolean failDrain;
        public int flow(Cell cell) {
            assertNotEquals(unloaded,chunk(cell));
            return water.containsKey(cell)?-1:levels.getOrDefault(cell,0);
        }
        public boolean changeFlow(Cell cell,int expected,int replacement) {
            if(flow(cell)!=expected||failDrain&&replacement==0)return false;
            if(replacement==0)levels.remove(cell);else levels.put(cell,replacement);
            return true;
        }
        CaveRiverBackwaterService openWithOutlet() {
            return new CaveRiverBackwaterService(Fixture.BODY,Fixture.KEY,0,data,this,mutations::watch,
                    CaveRiverBackwaterOutlets.survey(Fixture.MODEL,Fixture.BODY));
        }
        final Map<Cell,Block> water=new HashMap<>();
        final CaveRiverBackwaterMutationIndex mutations=new CaveRiverBackwaterMutationIndex();
        final CaveRiverBackwaterSavedData data=new CaveRiverBackwaterSavedData();
        final Set<Long> touched=new HashSet<>();
        Long unloaded;
        Cell nested;
        int failAt=-1,writes;
        long chunk(Cell cell){return ((long)(cell.x()>>4)<<32)^((cell.z()>>4)&0xffffffffL);}
        @Override public boolean loaded(int x,int z){return !Objects.equals(unloaded,((long)x<<32)^(z&0xffffffffL));}
        @Override public Block observe(Cell cell) {
            assertNotEquals(unloaded,chunk(cell),"read an unloaded chunk");
            return water.getOrDefault(cell,Block.AIR);
        }
        @Override public boolean compareAndSet(Cell cell,Block before,Block after) {
            assertEquals(before,observe(cell));
            touched.add(chunk(cell));
            if(++writes==failAt)return false;
            if(after==Block.AIR)water.remove(cell);else water.put(cell,after);
            if(writes==1&&nested!=null) {
                water.put(nested,Block.SOURCE_WATER);
                mutations.changed(nested);
            }
            return true;
        }
        CaveRiverBackwaterService open() {
            return new CaveRiverBackwaterService(Fixture.BODY,Fixture.KEY,0,data,this,mutations::watch);
        }
    }

    @Test void provedOutletReopensAndDrainsAtomicallyWithSources() {
        var w=new World();
        var edge=CaveRiverBackwaterOutlets.survey(Fixture.MODEL,Fixture.BODY).edges().getFirst();
        try(var service=w.openWithOutlet()) {
            assertEquals(45,w.mutations.watchedCells());
            assertFalse(service.spread(edge.from(),edge.to(),1));
            service.advance(60000,1);
            assertFalse(service.spread(edge.from(),edge.to(),0));
            assertFalse(service.spread(edge.from(),edge.to(),16));
            assertFalse(service.spread(edge.from(),new Cell(0,0,0),2));
            w.unloaded=w.chunk(edge.to());
            assertFalse(service.spread(edge.from(),edge.to(),2));
            w.unloaded=null;
            assertTrue(service.spread(edge.from(),edge.to(),3));
            assertFalse(service.spread(edge.from(),edge.to(),4));
            assertEquals(Map.of(edge.to(),3),w.levels);
        }
        assertThrows(IllegalArgumentException.class,w::open);
        try(var service=w.openWithOutlet()) {
            assertEquals(Set.of(edge.to()),service.snapshot().flow().snapshot().generatedFlow());
            var saved=w.data.get(Fixture.BODY.id());
            w.failDrain=true;
            assertEquals(Status.FAILED_ROLLED_BACK,service.advance(160000,0).status());
            assertEquals(saved,w.data.get(Fixture.BODY.id()));
            assertEquals(44,w.water.size());
            assertEquals(Map.of(edge.to(),3),w.levels);
            w.failDrain=false;
            assertEquals(45,service.advance(160000,0).writes());
            assertTrue(w.water.isEmpty()&&w.levels.isEmpty());
            assertTrue(service.snapshot().flow().snapshot().generatedFlow().isEmpty());
        }
    }

    @Test void externallyReplacedFlowIsNeverDrainedOrReclaimed() {
        var w=new World();
        var edge=CaveRiverBackwaterOutlets.survey(Fixture.MODEL,Fixture.BODY).edges().getFirst();
        try(var service=w.openWithOutlet()) {
            service.advance(60000,1);
            assertTrue(service.spread(edge.from(),edge.to(),1));
            w.levels.remove(edge.to());
            w.mutations.changed(edge.to());
            w.levels.put(edge.to(),1);
            w.mutations.changed(edge.to());
        }
        try(var service=w.openWithOutlet()) {
            assertEquals(44,service.advance(160000,0).writes());
            assertEquals(Map.of(edge.to(),1),w.levels);
            assertEquals(Set.of(edge.to()),service.snapshot().flow().snapshot().externalTombstones());
            w.levels.clear();
            service.advance(220000,1);
            assertFalse(service.spread(edge.from(),edge.to(),1));
        }
    }

    @Test void delayedLiquidRainCrossesTheLayerThenDrainsWithNoSyntheticWaterFromSnowOrGaps() {
        var w=new World();
        var survey=new CaveRiverStages.Survey(Fixture.BODY,53590,
                CaveRiverBackwaterOutlets.survey(Fixture.MODEL,Fixture.BODY));
        var router=PrecipitationRouter.ledgerFromZero(1);
        var sampled=new ArrayList<Long>();
        router.bind(new PrecipitationSource.LedgerSource(){
            public CellPrecipitation interval(int cell,long from,long to) {
                assertEquals(survey.head(),cell);
                assertEquals(40,to-from);
                sampled.add(from);
                double liquid=from>=80&&from<60000?40*WeatherSampler.P0*40:0;
                return new CellPrecipitation(liquid,100,from!=0,true);
            }
            public LedgerSlice slice(long from){return null;}
            public LedgerDay day(int day){return null;}
            public long closedThrough(){return 0;}
            public long ledgerTick(){return 160000;}
        });
        try(var service=w.openWithOutlet()) {
            long lag=survey.body().lagTicks();
            assertThrows(IllegalArgumentException.class,()->CaveRiverBackwaterCoordinator.sample(
                    service,survey,router,lag+39,true));
            assertTrue(sampled.isEmpty());
            CaveRiverBackwaterCoordinator.sample(service,survey,router,lag+120,true);
            assertEquals(40,service.snapshot().reservoir().tick());
            CaveRiverBackwaterCoordinator.sample(service,survey,router,lag+120,true);
            assertEquals(0,service.snapshot().reservoir().storage());
            for(int end=120;end<=60000;end+=40)
                CaveRiverBackwaterCoordinator.sample(service,survey,router,lag+end,true);
            assertEquals(44,w.water.size());
            assertEquals(1500,sampled.size());
            assertEquals(59960L,sampled.getLast().longValue());
            assertThrows(IllegalArgumentException.class,()->CaveRiverBackwaterCoordinator.sample(
                    service,survey,router,lag+60000,true));
            for(int end=60040;end<=160000;end+=40)
                CaveRiverBackwaterCoordinator.sample(service,survey,router,lag+end,true);
            assertEquals(4000,sampled.size());
            assertTrue(w.water.isEmpty());
            assertEquals(88,w.writes);
        }
    }

    @Test void returningAfterAStormDoesNotReplayHistoricalWaterBlocks() {
        var w=new World();
        try(var service=w.openWithOutlet()) {
            service.advance(60000,1,false);
            assertEquals(44,service.snapshot().reservoir().storage());
            assertEquals(0,w.writes);
            assertTrue(w.water.isEmpty());
        }
        try(var service=w.openWithOutlet()) {
            assertEquals(60000,service.snapshot().reservoir().tick());
            service.advance(160000,0,true);
            assertEquals(0,w.writes);
            service.advance(220000,1,false);
            assertEquals(0,w.writes);
            service.advance(220040,1,true);
            assertEquals(44,w.writes);
        }
    }

    @Test void levelHazardOffWithdrawsOwnedWaterWithoutTouchingEditedCells() {
        var w=new World();
        var edge=CaveRiverBackwaterOutlets.survey(Fixture.MODEL,Fixture.BODY).edges().getFirst();
        var edited=Fixture.BODY.stages().getFirst().cells().getLast();
        try(var service=w.openWithOutlet()) {
            service.advance(60000,1);
            assertTrue(service.spread(edge.from(),edge.to(),1));
            w.mutations.changed(edited);
            var state=service.snapshot().reservoir();
            CaveRiverBackwaterCoordinator.removeHazard(service);
            assertEquals(Map.of(edited,Block.SOURCE_WATER),w.water);
            assertTrue(w.levels.isEmpty());
            assertTrue(w.data.wetBodies().isEmpty());
            assertEquals(state,service.snapshot().reservoir());
            int writes=w.writes;
            CaveRiverBackwaterCoordinator.removeHazard(service);
            assertEquals(writes,w.writes);
        }
    }

    @Test void completeRainIntervalArrivesOnlyAtTheEndOfItsTravelLag() {
        assertEquals(0,CaveRiverBackwaterCoordinator.due(0,3084));
        assertEquals(0,CaveRiverBackwaterCoordinator.due(3123,3084));
        assertEquals(40,CaveRiverBackwaterCoordinator.due(3124,3084));
        assertEquals(80,CaveRiverBackwaterCoordinator.due(3164,3084));
        assertThrows(IllegalArgumentException.class,()->CaveRiverBackwaterCoordinator.due(40,-1));
        assertTrue(CaveRiverBackwaterCoordinator.near(Fixture.BODY,-162,321));
        assertFalse(CaveRiverBackwaterCoordinator.near(Fixture.BODY,0,0));
    }

    @Test void chunkSurveyRediscoversTheSameBasinFromEverySavedChunk() {
        var stages=CaveRiverStages.of(Fixture.MODEL);
        for(long chunk:Fixture.BODY.chunks()) {
            var nearby=stages.prepareChunk((int)(chunk>>32),(int)chunk);
            var survey=nearby.stream().filter(s->s.body().id()==Fixture.BODY.id()).findFirst().orElseThrow();
            assertEquals(53590,survey.head());
            assertEquals(Fixture.BODY,survey.body());
            assertEquals(CaveRiverBackwaterOutlets.survey(Fixture.MODEL,Fixture.BODY),survey.graph());
        }
    }

    @Test void surveyedSpillHasOneStableParentEvenWhenSourceOrderChanges() {
        var body=Fixture.BODY;
        var graph=CaveRiverBackwaterOutlets.survey(Fixture.MODEL,body);
        assertEquals(44,graph.sources().size());
        assertEquals(1,graph.flowCells().size());
        var edge=graph.edges().getFirst();
        assertTrue(Fixture.MODEL.caveRivers().column(edge.to().x(),edge.to().z()).stageOutlet(edge.to().y()));
        var stage=body.stages().getFirst();
        var copy=new CaveRiverStages.Body(body.id(),body.riverId(),body.courseId(),body.arc(),body.discharge(),
                body.outletRecharge(),body.lagTicks(),body.spillCells(),
                List.of(new CaveRiverStages.Stage(stage.level(),stage.cells().reversed(),stage.spillCells())),body.chunks());
        assertEquals(graph,CaveRiverBackwaterOutlets.survey(Fixture.MODEL,copy));
        var mismatch=new CaveRiverStages.Body(body.id(),body.riverId(),body.courseId(),body.arc(),body.discharge(),
                body.outletRecharge(),body.lagTicks(),2,
                List.of(new CaveRiverStages.Stage(stage.level(),stage.cells(),2)),body.chunks());
        assertThrows(IllegalArgumentException.class,()->CaveRiverBackwaterOutlets.survey(Fixture.MODEL,mismatch));
    }

    @Test void realBasinFillsThenDrainsAcrossFourChunksAfterReopen() {
        var w=new World();
        assertEquals(4,Fixture.BODY.chunks().size());
        try(var service=w.open()) {
            assertEquals(44,w.mutations.watchedCells());
            var fill=service.advance(60000,1);
            assertEquals(Status.APPLIED,fill.status());
            assertEquals(44,fill.writes());
            assertEquals(44,w.water.size());
            assertEquals(Fixture.BODY.chunks(),w.touched);
            assertEquals(0,service.advance(60040,1).writes());
        }
        assertEquals(0,w.mutations.watchedCells());
        try(var service=w.open()) {
            var drain=service.advance(160000,0);
            assertEquals(44,drain.writes());
            assertTrue(w.water.isEmpty());
            assertTrue(service.snapshot().ownership().generated().isEmpty());
        }
    }

    @Test void neighbourEditDuringFillSurvivesAbortAndRetry() {
        var w=new World();
        w.nested=Fixture.BODY.stages().getFirst().cells().getLast();
        try(var service=w.open()) {
            assertEquals(Status.FAILED_ROLLED_BACK,service.advance(60000,1).status());
            assertEquals(Map.of(w.nested,Block.SOURCE_WATER),w.water);
            assertEquals(Set.of(w.nested),service.snapshot().ownership().playerModified());
        }
        try(var service=w.open()) {
            assertEquals(43,service.advance(60000,1).writes());
            assertEquals(43,service.advance(160000,0).writes());
            assertEquals(Map.of(w.nested,Block.SOURCE_WATER),w.water);
        }
    }

    @Test void secondChunkFailureRollsBackEarlierChunksAndPreservesTheSave() {
        var w=new World();
        try(var service=w.open()) {
            service.advance(40,0);
            var saved=w.data.get(Fixture.BODY.id());
            var prior=service.snapshot();
            long first=Fixture.BODY.chunks().stream().min(Long::compare).orElseThrow();
            w.failAt=(int)Fixture.BODY.stages().getFirst().cells().stream().filter(c->w.chunk(c)==first).count()+1;
            assertEquals(Status.FAILED_ROLLED_BACK,service.advance(60000,1).status());
            assertEquals(2,w.touched.size());
            assertTrue(w.water.isEmpty());
            assertSame(prior,service.snapshot());
            assertSame(saved,w.data.get(Fixture.BODY.id()));
            assertEquals(44,service.advance(60000,1).writes());
        }
    }

    @Test void deferUnloadedPlacementAndRetryUnloadedRecession() {
        var w=new World();
        try(var service=w.open()) {
            long missing=Fixture.BODY.chunks().iterator().next();
            w.unloaded=missing;
            assertEquals(Status.UNLOADED,service.advance(60000,1).status());
            assertEquals(0,w.writes);
            w.unloaded=null;
            assertEquals(44,service.advance(60040,1).writes());
            w.unloaded=missing;
            assertEquals(Status.UNLOADED,service.advance(160000,0).status());
            assertFalse(w.water.isEmpty());
            assertTrue(w.water.keySet().stream().allMatch(c->w.chunk(c)==missing));
            w.unloaded=null;
            service.advance(160040,0);
            assertTrue(w.water.isEmpty());
        }
    }

    @Test void disablingPlacementRemovesOnlyOwnedWaterAndNeverMovesTheWeatherClock() {
        var w=new World();
        var edge=CaveRiverBackwaterOutlets.survey(Fixture.MODEL,Fixture.BODY).edges().getFirst();
        var cell=Fixture.BODY.stages().getFirst().cells().getLast();
        try(var service=w.openWithOutlet()) {
            service.advance(60000,1);
            assertTrue(service.spread(edge.from(),edge.to(),1));
            w.mutations.changed(cell);
            var before=service.snapshot().reservoir();
            w.unloaded=w.chunk(edge.from());
            assertEquals(Status.UNLOADED,service.withdraw().status());
            assertEquals(before,service.snapshot().reservoir());
            assertTrue(w.water.keySet().stream().allMatch(c->c.equals(cell)||w.chunk(c)==w.unloaded));
            w.unloaded=null;
            assertEquals(Status.APPLIED,service.withdraw().status());
            assertEquals(0,service.withdraw().writes());
            assertEquals(before,service.snapshot().reservoir());
            assertEquals(Map.of(cell,Block.SOURCE_WATER),w.water);
            assertTrue(w.levels.isEmpty());
            assertTrue(w.data.wetBodies().isEmpty());
        }
    }

    @Test void playerReplacementWithAnotherSourceIsNeverReclaimed() {
        var w=new World();
        var cell=Fixture.BODY.stages().getFirst().cells().getFirst();
        try(var service=w.open()) {
            service.advance(60000,1);
            w.water.remove(cell);
            w.mutations.changed(cell);
            w.water.put(cell,Block.SOURCE_WATER);
            w.mutations.changed(cell);
        }
        try(var service=w.open()) {
            assertTrue(service.snapshot().ownership().playerModified().contains(cell));
            assertEquals(43,service.advance(160000,0).writes());
            assertEquals(Map.of(cell,Block.SOURCE_WATER),w.water);
        }
    }
}
