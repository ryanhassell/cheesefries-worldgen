package org.realisticworldgen.fabric;

import net.minecraft.nbt.NbtOps;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.*;
import org.realisticworldgen.planet.atmosphere.*;
import org.realisticworldgen.planet.season.SeasonCalendar;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SnowReplayCalendarTests {
    private static final PlanetModel MODEL=new PlanetModel(847,
            new PlanetConfig(4096,32,8,.7,1,.45,63,PlanetConfig.Topology.BOUNDED,true));
    private static final long DAY=Year.TICKS_A_DAY;
    private static final SeasonCalendar PLAY=SeasonCalendar.identity().forPlay(0);
    private static final SurfaceSnowBudget.Policy POLICY=SurfaceSnowBudget.Policy.temperate();

    @Test void oldCellsAfterADroppedDayAndNewCellsStartAtTheSameLocalWinter() {
        var router=PrecipitationRouter.ledgerFromZero(131);
        var source=new SurfaceSnowService.Source(MODEL.fingerprint(),router.identity());
        for(int cell:new int[]{250,650,691}) {
            long date=(cell==250?125:269)*DAY;
            var locked=PLAY.withRate(date,0);
            for(long at:new long[]{date,date+320*DAY,date+350*DAY}) {
                var calendar=at==date+350*DAY?locked:PLAY;
                var empty=SurfaceSnowBudget.initial(MODEL.fingerprint(),router.identity(),cell,POLICY,at-DAY);
                var data=new SurfaceSnowSavedData();
                var routed=new SurfaceSnowService.Routed(router,(i,t)->fail(),(i,s)->fail(),
                        (i,a,b)->SurfaceSnowService.dryDay(MODEL,i,a,b,calendar),()->at,
                        (i,e)->SurfaceSnowService.climatologicalStart(MODEL,i,e,calendar));
                assertEquals(1,SurfaceSnowService.advance(data,source,at,List.of(cell),routed).initializedCells());
                var pack=data.cells().get(cell);
                assertEquals(at,pack.nextWeatherTick());
                assertEquals(empty.sourceIdentity(),pack.sourceIdentity());
                assertEquals(cell==250?79.7184:cell==650?12.3478:0,pack.storedSweMm(),.001);
                data.set(Map.of(cell,empty));
                assertEquals(DAY,SurfaceSnowService.advance(data,source,at,List.of(cell),routed).drySubstitutedTicks());
                assertEquals(pack,data.cells().get(cell));
                assertFalse(SurfaceSnowService.advance(data,source,at,List.of(cell),routed).changed());
            }
        }
    }

    @Test void drySpanKeepsWeatherDayAndUsesHistoricalMidpointForAirOnly() {
        var calendar=PLAY.withRate(269*DAY,0);
        for(long start:new long[]{125*DAY,269*DAY,320*DAY}) {
            int cell=805;
            double[] p=MODEL.grid.block(MODEL.grid.face(cell),MODEL.grid.x(cell),MODEL.grid.z(cell));
            var raw=SurfaceMicroclimate.sample(MODEL,p[0],p[1],start+600,0,0);
            var air=SurfaceMicroclimate.sample(MODEL,p[0],p[1],calendar.seasonTick(start+600),0,0);
            var dry=SurfaceSnowService.dryDay(MODEL,cell,start,start+1200,calendar);
            assertEquals(0,dry.precipitation().totalMm());
            assertEquals(raw.surfaceCelsius()-raw.airCelsius()+air.airCelsius(),dry.meanSurfaceCelsius(),1e-9);
            assertEquals(raw.surfaceCelsius(),SurfaceSnowService.dryDay(MODEL,cell,start,start+1200).meanSurfaceCelsius());
        }
    }

    @Test void normalAndLongClosedSpansRetainRecordedSnowRegardlessOfCurrentCalendar() {
        for(int span:new int[]{1200,4800,14400}) {
            var f=new SnowLedgerStartupTests();
            var start=SnowLedgerStartupTests.START;
            var log=PrecipitationLedger.of(f.statics,f.model,start);
            log.store().add(5,0,7);
            for(int i=0;i<f.grid.count();i++)log.store().addMeans(i,span,-12,.5,0,0,0,0);
            assertNotNull(log.store().close(start+span));
            var view=log.view(1,0);
            f.router.bind(view);
            var initial=f.river.slice().orElseThrow();
            var canopy=SurfaceRiverSliceRoute.dry(initial.canopy().authority(),start,span,initial.canopy().previous()).canopy();
            var held=new HydrologySliceRecord(start,start+span,canopy,initial.bridge(),null);
            var queued=new java.util.ArrayList<Runnable>();
            var future=SurfaceFullSnowSliceHandoff.requestSlice(f.model,f.ledger,f.router,view,held,f.runoff,queued::add,PLAY);
            f.router.bind(null);
            queued.getFirst().run();
            var result=future.join().slice();
            assertFalse(result.runoff().gap());
            assertTrue(result.runoff().budget().closes());
            var before=initial.bridge().snow().state(5);
            var after=result.snow().snow().state().state(5);
            assertEquals(7,after.cumulativeSnowfallSweMm()-before.cumulativeSnowfallSweMm(),1e-6);
            assertEquals(start+span,after.nextWeatherTick());
        }
    }

    @Test void missingFullSpanMatchesSparseDryMidpointAndCreditsNoNewWater() {
        var f=new SnowLedgerStartupTests();
        var held=f.river.slice().orElseThrow();
        var view=f.weather(held.sliceEnd(),false,0);
        var calendar=SeasonCalendar.startingAt(12*DAY).withRate(0,0);
        f.router.bind(view);
        var dry=SurfaceFullSnowSliceHandoff.requestSlice(f.model,f.ledger,f.router,view,held,f.runoff,Runnable::run,calendar)
                .join().slice();
        assertTrue(dry.runoff().gap());
        assertEquals(0,dry.runoff().budget().deliveredM3());
        for(int cell:new int[]{210,805}) {
            var before=held.bridge().snow().state(cell);
            long mid=held.sliceStart()+600;
            double[] p=f.model.grid.block(f.model.grid.face(cell),f.model.grid.x(cell),f.model.grid.z(cell));
            double temp=SurfaceMicroclimate.sampleAtSeason(f.model,p[0],p[1],mid,0,calendar.seasonTick(mid),0,0).surfaceCelsius();
            var expected=SurfaceSnowBudget.advance(POLICY,before,held.sliceEnd(),
                    new org.realisticworldgen.planet.CellPrecipitation(0,0),temp);
            assertEquals(expected.state().storedSweMm(),dry.snow().snow().state().state(cell).storedSweMm());
            assertEquals(before.cumulativeSnowfallSweMm(),dry.snow().snow().state().state(cell).cumulativeSnowfallSweMm());
        }
    }

    @Test void resumePreviouslyPreparedCoarseSpanOnlyOnExactPendingMatch() {
        var f=new SnowLedgerStartupTests();
        long start=SnowLedgerStartupTests.START,graph=SnowLedgerStartupTests.GRAPH;
        var initial=f.river.slice().orElseThrow();
        var canopy=SurfaceRiverSliceRoute.dry(initial.canopy().authority(),start,4800,initial.canopy().previous()).canopy();
        var held=new HydrologySliceRecord(start,start+4800,canopy,initial.bridge(),null);
        f.river.installSlice(graph,f.river.snapshot(),held,true);
        var log=PrecipitationLedger.of(f.statics,f.model,start);
        for(int i=0;i<f.grid.count();i++)log.store().addMeans(i,4800,-30,.5,0,0,0,0);
        log.store().close(start+4800);
        var view=log.view(1,0);
        f.router.bind(view);
        var old=SurfaceFullSnowRiverPendingBoundary.prepareSliceAsync(initial.bridge(),canopy,
                f.adapter.sliceForcing(start,4800),POLICY,f.runoff,false,Runnable::run).join();
        var recorded=SnowRunoffBridge.prepare(POLICY,initial.bridge(),f.ledger.prepare(view.slice(start)),4800);
        assertNotEquals(old.slice().snow().meltDigest(),recorded.meltDigest());
        var result=SurfaceFullSnowRiverPendingBoundary.reconcileSlice(f.river,graph,old);
        var session=SurfaceFullSnowRouteTransaction.openSlice(f.river,graph,result);
        SurfaceFullSnowRouteTransaction.routeSliceBatch(session,f.flow,start+1000,
                SurfaceFullSnowRouteTransaction.prepareSliceInflow(f.flow,result.slice()));
        var tag=SurfaceRiverFlowSavedData.CODEC.encodeStart(NbtOps.INSTANCE,f.river).getOrThrow();
        var saved=SurfaceRiverFlowSavedData.CODEC.parse(NbtOps.INSTANCE,tag).getOrThrow();
        var check=SurfaceFullSnowSliceHandoff.requestSlice(f.model,f.ledger,f.router,view,
                saved.slice().orElseThrow(),f.runoff,Runnable::run,PLAY).join();
        assertEquals(start+1000,SurfaceFullSnowRiverPendingBoundary.reconcileSlice(saved,graph,check).creditedThroughTick());
        assertEquals(old.slice().snow().meltDigest(),check.slice().snow().meltDigest());
    }

    @Test void syntheticYearsUseAverageSunlightInsteadOfRepeatingOneSolarHour() {
        for(int cell:new int[]{250,691})for(long day:new long[]{122,125,269,289}) {
            long cursor=day*DAY;
            var actual=SurfaceSnowBudget.initial(MODEL.fingerprint(),131,cell,POLICY,cursor);
            var seeded=SurfaceSnowService.climatologicalStart(MODEL,cell,actual,PLAY);
            var date=SurfaceSnowBudget.initial(MODEL.fingerprint(),131,cell,POLICY,PLAY.seasonTick(cursor));
            double[] p=MODEL.grid.block(MODEL.grid.face(cell),MODEL.grid.x(cell),MODEL.grid.z(cell));
            var mean=SurfaceSnowClimatology.seed(POLICY,date,AtmosphereInputs.annualRainMm(MODEL.moisture(cell)),t->{
                double sum=0;
                for(int hour=0;hour<24;hour++)
                    sum+=SurfaceMicroclimate.sampleWithSunOffset(MODEL,p[0],p[1],t,
                            Math.floorMod(hour*1000+500-t,DAY),0,0).surfaceCelsius();
                return sum/24;
            });
            assertEquals(mean.storedSweMm(),seeded.storedSweMm(),1.5);
            assertEquals(actual.sourceIdentity(),seeded.sourceIdentity());
            assertEquals(cursor,seeded.nextWeatherTick());
        }
    }
}
