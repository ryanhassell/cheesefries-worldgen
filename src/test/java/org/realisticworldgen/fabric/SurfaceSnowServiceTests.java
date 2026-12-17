package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.CellPrecipitation;
import org.realisticworldgen.planet.PrecipitationRouter;
import org.realisticworldgen.planet.PrecipitationSource;
import org.realisticworldgen.planet.atmosphere.LedgerDay;
import org.realisticworldgen.planet.atmosphere.LedgerSlice;
import org.realisticworldgen.planet.SurfaceSnowBudget;
import org.realisticworldgen.planet.Year;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SurfaceSnowServiceTests {
    private static final SurfaceSnowService.Source SOURCE=new SurfaceSnowService.Source(44,55);

    @Test void dayZeroInitializationIsPersistedWithoutElapsedSteps() {
        var data=new SurfaceSnowSavedData();var result=SurfaceSnowService.advance(data,SOURCE,9_000,List.of(7),source(new ArrayList<>()));
        assertEquals(1,result.initializedCells());assertTrue(result.changed());
        assertEquals(0,data.cells().get(7).nextWeatherTick());
    }

    @Test void firstVisitReplaysRetainedWeatherToOneCoherentCurrentState() {
        var data=new SurfaceSnowSavedData();var calls=new ArrayList<Long>();
        var result=SurfaceSnowService.advance(data,SOURCE,2*Year.TICKS_A_DAY+9_000,List.of(7),source(calls));
        assertEquals(1,result.initializedCells());assertEquals(2,result.advancedDays());
        assertEquals(List.of(0L,Year.TICKS_A_DAY),calls);
        assertEquals(2*Year.TICKS_A_DAY,data.cells().get(7).nextWeatherTick());
    }

    @Test void revisitAndRestartReplayEachUnseenDayExactlyOnce() {
        var data=new SurfaceSnowSavedData();SurfaceSnowService.advance(data,SOURCE,0,List.of(7),source(new ArrayList<>()));
        var calls=new ArrayList<Long>();
        var caughtUp=SurfaceSnowService.advance(data,SOURCE,3*Year.TICKS_A_DAY,List.of(7),source(calls));
        assertEquals(List.of(0L,Year.TICKS_A_DAY,2*Year.TICKS_A_DAY),calls);
        assertEquals(3,caughtUp.advancedDays());assertEquals(0,caughtUp.remainingDays());
        assertEquals(3*Year.TICKS_A_DAY,data.cells().get(7).nextWeatherTick());
        assertEquals(3,data.cells().get(7).storedSweMm(),1e-12);
        var replay=new ArrayList<Long>();
        var unchanged=SurfaceSnowService.advance(data,SOURCE,3*Year.TICKS_A_DAY,List.of(7),source(replay));
        assertEquals(0,unchanged.advancedDays());assertFalse(unchanged.changed());
        assertTrue(replay.isEmpty(),"a persisted cursor must prevent double credit after restart");
    }

    @Test void catchupSliceSpreadsWholeCellTransactionsAcrossTicks() {
        var cells=java.util.stream.IntStream.range(0,32).boxed().toList();var seen=new java.util.HashSet<Integer>();
        for(int tick=0;tick<32;tick++){var slice=SurfaceSnowService.catchupSlice(cells,tick,1);assertEquals(1,slice.size());seen.addAll(slice);}
        assertEquals(new java.util.HashSet<>(cells),seen);
    }

    @Test void loadedViewCellDiscoveryIncludesDistinctFarEdgeAndDeduplicatesSharedCells() {
        var chunks=List.of(1L,2L,99L);var cells=SurfaceSnowService.distinctCells(chunks,key->key==99?900:7);
        assertEquals(List.of(7,900),cells,"a render-distance edge cell must enter physical catch-up");
    }

    @Test void chunkDiscoveryIncludesInteriorCellMissedByCenterAndCorners() {
        int[] cells=SurfaceSnowService.chunkCells(3,-2,(x,z)->Math.floorMod(x,16)==7&&Math.floorMod(z,16)==6?99:1);
        assertArrayEquals(new int[]{1,99},cells,"every projected column's physical cell must be enrolled, including seam interiors");
    }

    @Test void rotatingRoundRobinEventuallySelectsEveryPlayerUnderCellCap() {
        var players=new ArrayList<SurfaceSnowService.CellCandidate>();
        for(int player=0;player<40;player++) {int cell=10_000-player;
            players.add(candidate->candidate==0?cell:null);}
        var seen=new java.util.HashSet<Integer>();
        seen.addAll(SurfaceSnowService.selectRoundRobin(players,0,1,256,32));
        seen.addAll(SurfaceSnowService.selectRoundRobin(players,32,1,256,32));
        assertEquals(40,seen.size(),"rotation must give players beyond the first capped pass a turn");
        assertEquals(10_000,SurfaceSnowService.selectRoundRobin(players,0,1,256,32).getFirst(),
                "selection must retain fair insertion order rather than lowest cell id");
    }

    @Test void catchUpIsBoundedAndRemainsContiguous() {
        var data=new SurfaceSnowSavedData();SurfaceSnowService.advance(data,SOURCE,0,List.of(7),source(new ArrayList<>()));
        var first=new ArrayList<Long>();var result=SurfaceSnowService.advance(data,SOURCE,10*Year.TICKS_A_DAY,List.of(7),source(first),
                SurfaceSnowSavedData.MAX_PERSISTED_CELLS,4);
        assertEquals(4,first.size());assertEquals(6,result.remainingDays());
        assertEquals(4*Year.TICKS_A_DAY,data.cells().get(7).nextWeatherTick());
        var second=new ArrayList<Long>();SurfaceSnowService.advance(data,SOURCE,10*Year.TICKS_A_DAY,List.of(7),source(second));
        assertEquals(4*Year.TICKS_A_DAY,second.getFirst());
    }

    @Test void chunkLoadCatchUpReplaysAtMostOneYearWithoutSkippingDays() {
        var data=new SurfaceSnowSavedData();SurfaceSnowService.advance(data,SOURCE,0,List.of(7),source(new ArrayList<>()));
        var calls=new ArrayList<Long>();
        var first=SurfaceSnowService.advance(data,SOURCE,40*Year.TICKS_A_DAY,List.of(7),source(calls),
                SurfaceSnowSavedData.MAX_PERSISTED_CELLS,Year.DAYS);
        assertEquals(Year.DAYS,first.advancedDays());assertEquals(8,first.remainingDays());
        assertEquals(0L,calls.getFirst());assertEquals(31*Year.TICKS_A_DAY,calls.getLast());
        var second=SurfaceSnowService.advance(data,SOURCE,40*Year.TICKS_A_DAY,List.of(7),source(calls),
                SurfaceSnowSavedData.MAX_PERSISTED_CELLS,Year.DAYS);
        assertEquals(8,second.advancedDays());assertEquals(0,second.remainingDays());
        assertEquals(40*Year.TICKS_A_DAY,data.cells().get(7).nextWeatherTick());
        assertThrows(IllegalArgumentException.class,()->SurfaceSnowService.advance(data,SOURCE,0,List.of(7),
                source(new ArrayList<>()),SurfaceSnowSavedData.MAX_PERSISTED_CELLS,Year.DAYS+1));
    }

    @Test void changedSourceReanchorsInsteadOfReplayingIncompatibleForcing() {
        var data=new SurfaceSnowSavedData();SurfaceSnowService.advance(data,SOURCE,0,List.of(7),source(new ArrayList<>()));
        SurfaceSnowService.advance(data,SOURCE,Year.TICKS_A_DAY,List.of(7),source(new ArrayList<>()));
        var calls=new ArrayList<Long>();var changed=new SurfaceSnowService.Source(44,56);
        var result=SurfaceSnowService.advance(data,changed,5*Year.TICKS_A_DAY,List.of(7),source(calls));
        assertEquals(1,result.initializedCells());
        assertEquals(List.of(0L,Year.TICKS_A_DAY,2*Year.TICKS_A_DAY,3*Year.TICKS_A_DAY,4*Year.TICKS_A_DAY),calls);
        assertEquals(5*Year.TICKS_A_DAY,data.cells().get(7).nextWeatherTick());
    }

    @Test void fullLedgerAdvancesExistingCellsAndSkipsNewOnesWithoutEviction() {
        var data=new SurfaceSnowSavedData();
        SurfaceSnowService.advance(data,SOURCE,0,List.of(7),source(new ArrayList<>()),1);
        var calls=new ArrayList<Long>();
        var result=SurfaceSnowService.advance(data,SOURCE,Year.TICKS_A_DAY,List.of(7,9),source(calls),1);
        assertEquals(List.of(0L),calls);assertEquals(1,result.advancedDays());assertEquals(0,result.initializedCells());
        assertEquals(java.util.Set.of(7),data.cells().keySet());
        assertEquals(Year.TICKS_A_DAY,data.cells().get(7).nextWeatherTick());
    }

    @Test void onePassCannotInitializePastPersistenceCap() {
        var data=new SurfaceSnowSavedData();
        var result=SurfaceSnowService.advance(data,SOURCE,0,List.of(7,9,11),source(new ArrayList<>()),2);
        assertEquals(2,result.initializedCells());assertEquals(java.util.Set.of(7,9),data.cells().keySet());
    }

    @Test void migratedSchemaOneStateContinuesWithoutReanchoring() {
        long identity=SurfaceSnowBudget.initial(44,55,7,SurfaceSnowBudget.Policy.temperate(),0).sourceIdentity();
        String json="""
                {"schema":1,"cells":[{"cell":7,"source":%d,"tick":0,"stored_swe_mm":1,
                "snowfall_swe_mm":1,"melt_mm":0}]}""".formatted(identity);
        var data=SurfaceSnowSavedData.CODEC.parse(JsonOps.INSTANCE,JsonParser.parseString(json)).getOrThrow();
        var result=SurfaceSnowService.advance(data,SOURCE,Year.TICKS_A_DAY,List.of(7),source(new ArrayList<>()));
        assertEquals(0,result.initializedCells());assertEquals(1,result.advancedDays());
        assertTrue(data.cells().get(7).storedSweMm()>1,"the migrated SWE must survive service catch-up");
        assertTrue(data.cells().get(7).bulkDensityKgM3()>100&&data.cells().get(7).bulkDensityKgM3()<300);
    }

    // ---- P3-6w: the router-aware advance (LEDGER slices, GAP, CATALOG identity) ----

    private static final long DAY=Year.TICKS_A_DAY,SLICE=SurfaceSnowService.SLICE_TICKS;

    /** A ledger that holds exactly the slices put into it. */
    private static final class Slices implements PrecipitationSource.LedgerSource {
        final Map<Long,LedgerSlice> slices=new HashMap<>();long closed;
        void put(long from,long to) {
            slices.put(from,new LedgerSlice(from,to,new int[0],new float[0],new float[0],new float[0],new float[0],
                    new float[0],new float[0],new float[0],new float[0]));
            closed=Math.max(closed,to);
        }
        @Override public LedgerSlice slice(long start){return slices.get(start);}
        @Override public org.realisticworldgen.planet.atmosphere.CellPrecipitation interval(int cell,long from,long to){
            return new org.realisticworldgen.planet.atmosphere.CellPrecipitation(0,0,false,false);}
        @Override public LedgerDay day(int day){return null;}
        @Override public long closedThrough(){return closed;}
        @Override public long ledgerTick(){return closed;}
    }

    /** A router on the ledger from {@code switchDay}: GAP before, LEDGER after. */
    private static PrecipitationRouter switched(int switchDay,Slices ledger) {
        var router=PrecipitationRouter.gapFromZero(7);router.bind(ledger);
        router.scheduleAt((long)(switchDay-2)*DAY+5,(long)switchDay*DAY);
        assertEquals(PrecipitationRouter.Outcome.ACTIVATED,router.onTick((long)switchDay*DAY,true,false));
        return router;
    }

    private static SurfaceSnowService.Day catalogDay(long dayStart) {
        return new SurfaceSnowService.Day(new CellPrecipitation(1+(dayStart/DAY)%3,0.25*((dayStart/DAY)%2)),-4+(dayStart/DAY)%3);
    }
    private static SurfaceSnowService.Routed routed(PrecipitationRouter router,java.util.function.LongSupplier firstRetained,
                                                    List<Long> sliceCalls,List<long[]> dryCalls) {
        return new SurfaceSnowService.Routed(router,(cell,from)->catalogDay(from),
                (cell,slice)->{sliceCalls.add(slice.startTick());
                    return new SurfaceSnowService.Day(new CellPrecipitation(0.5,0),-6);},
                (cell,from,to)->{dryCalls.add(new long[]{from,to});return new SurfaceSnowService.Day(new CellPrecipitation(0,0),-3);},
                firstRetained);
    }
    private static SurfaceSnowService.Routed routed(PrecipitationRouter router) {
        return routed(router,()->0,new ArrayList<>(),new ArrayList<>());
    }

    @Test void ledgerSlicesAreCommittedAtSliceEdgesAndEveryMillimetreIsCountedOnce() {
        var ledger=new Slices();var router=switched(2,ledger);var data=new SurfaceSnowSavedData();
        var sliceCalls=new ArrayList<Long>();var dry=new ArrayList<long[]>();
        var src=routed(router,()->0,sliceCalls,dry);
        // catalog days 0 and 1, then the ledger from day 2; the first two ledger slices are closed
        SurfaceSnowService.advance(data,SOURCE,2*DAY,List.of(7),src);
        assertEquals(2*DAY,data.cells().get(7).nextWeatherTick());
        double beforeSnow=data.cells().get(7).cumulativeSnowfallSweMm();
        ledger.put(2*DAY,2*DAY+SLICE);ledger.put(2*DAY+SLICE,2*DAY+2*SLICE);
        var result=SurfaceSnowService.advance(data,SOURCE,2*DAY+2*SLICE+5,List.of(7),src);
        assertEquals(2,result.advancedDays(),"two slices advanced");
        assertEquals(List.of(2*DAY,2*DAY+SLICE),sliceCalls);
        assertEquals(2*DAY+2*SLICE,data.cells().get(7).nextWeatherTick(),"the cursor is a slice edge");
        assertEquals(beforeSnow+2*0.5,data.cells().get(7).cumulativeSnowfallSweMm(),1e-9,"two slices of 0.5 mm, none twice");
        // a repeated visit credits nothing and asks for no slice again
        sliceCalls.clear();var again=SurfaceSnowService.advance(data,SOURCE,2*DAY+2*SLICE+5,List.of(7),src);
        assertEquals(0,again.advancedDays());assertTrue(sliceCalls.isEmpty());
        // an unclosed slice, and a closed slice that ends after the clock, make the cell wait
        var wait=SurfaceSnowService.advance(data,SOURCE,2*DAY+3*SLICE+SLICE-1,List.of(7),src);
        assertEquals(0,wait.advancedDays());
        ledger.put(2*DAY+2*SLICE,2*DAY+3*SLICE);
        assertEquals(0,SurfaceSnowService.advance(data,SOURCE,2*DAY+3*SLICE-1,List.of(7),src).advancedDays(),"not yet at the clock");
        assertEquals(1,SurfaceSnowService.advance(data,SOURCE,2*DAY+3*SLICE,List.of(7),src).advancedDays());
        assertEquals(1,dry.size(),"only the GAP before the switch is dry-substituted, the ledger answers the rest");
    }

    @Test void aFallbackGapIsCreditedDryAndCountedUntilTheLedgerResumes() {
        var ledger=new Slices();var router=switched(2,ledger);var data=new SurfaceSnowSavedData();
        var sliceCalls=new ArrayList<Long>();var dry=new ArrayList<long[]>();
        var src=routed(router,()->0,sliceCalls,dry);
        SurfaceSnowService.advance(data,SOURCE,2*DAY,List.of(7),src);
        ledger.put(2*DAY,2*DAY+SLICE);ledger.put(2*DAY+SLICE,2*DAY+2*SLICE);
        SurfaceSnowService.advance(data,SOURCE,2*DAY+2*SLICE,List.of(7),src);
        router.fallbackToGap(2*DAY+2*SLICE);   // GAP from 2 slices in; there is no catalog to come back to
        var after=SurfaceSnowService.advance(data,SOURCE,3*DAY+4*SLICE,List.of(7),src);
        assertEquals(3*DAY+4*SLICE,data.cells().get(7).nextWeatherTick(),"the gap is walked to the clock");
        assertEquals(2,dry.size(),"the GAP before the switch, then the fallback GAP");
        assertArrayEquals(new long[]{2*DAY+2*SLICE,3*DAY+4*SLICE},dry.get(1));
        assertEquals(DAY+2*SLICE,after.drySubstitutedTicks(),"the gap's ticks are counted, not hidden");
        // the gap keeps being walked dry as the clock moves on
        SurfaceSnowService.advance(data,SOURCE,4*DAY,List.of(7),src);
        assertEquals(4*DAY,data.cells().get(7).nextWeatherTick());
    }

    @Test void aSliceTheLedgerAlreadyDroppedIsCountedDryButAnOpenSliceWaits() {
        var ledger=new Slices();var router=switched(2,ledger);var data=new SurfaceSnowSavedData();
        var dry=new ArrayList<long[]>();
        long[] first={2*DAY+3*SLICE};
        var src=routed(router,()->first[0],new ArrayList<>(),dry);
        SurfaceSnowService.advance(data,SOURCE,2*DAY,List.of(7),src);
        dry.clear();   // the GAP before the switch was walked dry; only what follows is under test
        ledger.put(2*DAY+3*SLICE,2*DAY+4*SLICE);          // retained from the fourth slice on
        var r=SurfaceSnowService.advance(data,SOURCE,2*DAY+4*SLICE,List.of(7),src);
        assertEquals(3*SLICE,r.drySubstitutedTicks(),"three dropped slices, counted");
        // CL-2 step 1: the zero pack (a GAP-walked dry cell) takes its three dropped slices as ONE dry span, not three
        assertEquals(1,dry.size());assertEquals(2,r.advancedDays());
        assertEquals(2*DAY+4*SLICE,data.cells().get(7).nextWeatherTick());
        // no dropped slice when the ledger still retains from before the cursor: the cell just waits
        var waiting=new SurfaceSnowSavedData();var none=new ArrayList<long[]>();
        var src2=routed(router,()->0,new ArrayList<>(),none);
        SurfaceSnowService.advance(waiting,SOURCE,2*DAY+10*SLICE,List.of(7),src2);
        assertEquals(2*DAY,waiting.cells().get(7).nextWeatherTick(),"waits at the first unanswered slice");
        assertEquals(1,none.size(),"only the GAP before the switch is walked dry; nothing after it");
    }

    // ---- a new world: no record before the ledger's origin, so the cell starts from its climatological pack ----

    private static final SurfaceSnowBudget.Policy POLICY=SurfaceSnowBudget.Policy.temperate();
    private static SurfaceSnowService.SeedSource seedOf(double annualMean,double swing) {
        return (cell,empty)->org.realisticworldgen.planet.SurfaceSnowClimatology.seed(POLICY,empty,420,
                tick->annualMean+swing*Math.cos(2*Math.PI*(Math.floorMod(tick,Year.TICKS)/(double)Year.TICKS-Year.SUMMER)));
    }
    /** A ledger-from-zero router holding every slice in [from, to). */
    private static PrecipitationRouter ledgerWorld(Slices ledger,long from,long to) {
        var router=PrecipitationRouter.ledgerFromZero(7);router.bind(ledger);
        for(long t=from;t<to;t+=SLICE)ledger.put(t,t+SLICE);
        return router;
    }
    private static SurfaceSnowService.Routed seeded(PrecipitationRouter router,long firstRetained,
                                                    SurfaceSnowService.SeedSource seed,List<long[]> dryCalls,int temp) {
        return new SurfaceSnowService.Routed(router,(cell,from)->catalogDay(from),
                (cell,slice)->new SurfaceSnowService.Day(new CellPrecipitation(0,0),temp),
                (cell,from,to)->{dryCalls.add(new long[]{from,to});return new SurfaceSnowService.Day(new CellPrecipitation(0,0),temp);},
                ()->firstRetained,seed);
    }

    @Test void aNewWorldColdCellIsReadyOnItsFirstVisitWithAWinterSnowpack() {
        long now=(long)(Year.WINTER*Year.TICKS)/DAY*DAY+10*DAY;   // ledger origin long past; two days still retained
        long retained=now-2*DAY;
        var ledger=new Slices();var router=ledgerWorld(ledger,retained,now);var data=new SurfaceSnowSavedData();
        var dry=new ArrayList<long[]>();
        var src=seeded(router,retained,seedOf(-4,12),dry,-12);
        var r=SurfaceSnowService.advance(data,SOURCE,now,List.of(7),src);
        var state=data.cells().get(7);
        assertEquals(now,state.nextWeatherTick(),"one visit reaches the current boundary: the chunk can be sent projected");
        assertEquals(0,r.remainingDays());assertEquals(0,r.drySubstitutedTicks(),"nothing before the origin is credited dry");
        assertTrue(dry.isEmpty());
        assertTrue(state.storedSweMm()>0);
        assertTrue(org.realisticworldgen.planet.SurfaceSnowVisualLedger.layersFor(state)>=1,"the projection lays snow layers");
        assertTrue(SurfaceSnowProjectionService.physicalReady(cell->data.cells().get(cell),List.of(7),now-now%DAY));
        // revert proof: without the climatological start the same visit leaves bare ground and counts the missing history dry
        var oldData=new SurfaceSnowSavedData();var oldDry=new ArrayList<long[]>();
        var old=SurfaceSnowService.advance(oldData,SOURCE,now,List.of(7),seeded(router,retained,null,oldDry,-12));
        assertTrue(old.drySubstitutedTicks()>0,"the old path credits the missing history dry");
        assertEquals(0,oldData.cells().get(7).storedSweMm(),"and the cell is bare");
        // (before CL-2 step 1 this cell was not even ready after one visit: 440 dropped slices at 48 a visit)
        assertEquals(now,oldData.cells().get(7).nextWeatherTick(),"a zero pack now crosses the dropped history in the one visit");
    }

    @Test void aNewWorldWarmCellStartsBareButReady() {
        long now=(long)(Year.WINTER*Year.TICKS)/DAY*DAY+10*DAY,retained=now-2*DAY;
        var ledger=new Slices();var router=ledgerWorld(ledger,retained,now);var data=new SurfaceSnowSavedData();
        SurfaceSnowService.advance(data,SOURCE,now,List.of(7),seeded(router,retained,seedOf(22,4),new ArrayList<>(),20));
        assertEquals(now,data.cells().get(7).nextWeatherTick());
        assertEquals(0,data.cells().get(7).storedSweMm());
    }

    @Test void aWorldJustCreatedSeedsAtTickZeroToo() {
        long now=3*SLICE;
        var ledger=new Slices();var router=ledgerWorld(ledger,0,now);var data=new SurfaceSnowSavedData();
        var seen=new ArrayList<Long>();
        SurfaceSnowService.advance(data,SOURCE,now,List.of(7),seeded(router,0,(cell,empty)->{seen.add(empty.nextWeatherTick());
            return seedOf(-4,12).seed(cell,empty);},new ArrayList<>(),-12));
        assertEquals(List.of(0L),seen,"the seed is taken once, at the start of the record");
        assertEquals(now,data.cells().get(7).nextWeatherTick());
        assertTrue(data.cells().get(7).storedSweMm()>0,"snowy plains are not bare at the start of a world");
    }

    @Test void aCellWithARealLedgerHistoryReplaysExactlyAsBefore() {
        long now=34*DAY;
        var ledger=new Slices();var router=ledgerWorld(ledger,0,now);   // the ledger holds the whole 32-day window
        var withSeed=new SurfaceSnowSavedData();var without=new SurfaceSnowSavedData();
        var a=seeded(router,0,seedOf(-4,12),new ArrayList<>(),-6);var b=seeded(router,0,null,new ArrayList<>(),-6);
        for(int visit=0;visit<20;visit++){
            SurfaceSnowService.advance(withSeed,SOURCE,now,List.of(7),a);
            SurfaceSnowService.advance(without,SOURCE,now,List.of(7),b);
        }
        assertEquals(now,without.cells().get(7).nextWeatherTick());
        assertEquals(without.cells(),withSeed.cells(),"a window that starts after tick 0 and is fully retained is replayed unchanged");
        // and a persisted cell is never re-seeded
        var kept=new SurfaceSnowSavedData();
        SurfaceSnowService.advance(kept,SOURCE,now-3*SLICE,List.of(7),b);
        var copy=new SurfaceSnowSavedData();copy.set(new java.util.LinkedHashMap<>(kept.cells()));
        SurfaceSnowService.advance(kept,SOURCE,now,List.of(7),a);SurfaceSnowService.advance(copy,SOURCE,now,List.of(7),b);
        assertEquals(copy.cells(),kept.cells());
    }

    @Test void catchUpVisitsOnlyTheCellsThatAreBehind() {
        var data=new SurfaceSnowSavedData();long now=5*DAY+300;long limit=now-now%SLICE;
        var states=new java.util.LinkedHashMap<Integer,SurfaceSnowBudget.State>();
        states.put(1,SurfaceSnowBudget.initial(44,55,1,POLICY,limit));          // current
        states.put(2,SurfaceSnowBudget.initial(44,55,2,POLICY,limit-SLICE));   // behind one slice
        data.set(states);
        assertEquals(List.of(2,3),SurfaceSnowService.behind(List.of(1,2,3),data,now),"ready cells give way to new and lagging ones");
        assertEquals(List.of(),SurfaceSnowService.behind(List.of(1),data,now));
    }

    @Test void dryTallyKeepsAnExactTotalAndRateLimitsItsLog() {
        var tally=new SurfaceSnowService.DryTally();long gap=SurfaceSnowService.DRY_LOG_INTERVAL_NANOS;
        assertFalse(tally.record(0,5,gap),"nothing lost, nothing logged");
        assertEquals(0,tally.total());
        assertTrue(tally.record(1_200,10,gap),"the first loss is always logged");
        assertFalse(tally.record(2_400,10+gap/2,gap),"inside the interval: counted, not logged");
        assertTrue(tally.record(1_200,10+gap,gap),"logged again once the interval has passed");
        assertFalse(tally.record(-5,10+3*gap,gap),"negative counts are ignored");
        assertEquals(4_800,tally.total());
    }

    private static SurfaceSnowService.DaySource source(List<Long> calls) {
        return (cell,from)->{calls.add(from);return new SurfaceSnowService.Day(new CellPrecipitation(1,0),-5);};
    }
}
