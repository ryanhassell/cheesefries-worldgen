package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.*;
import org.realisticworldgen.planet.atmosphere.*;
import org.realisticworldgen.planet.season.SeasonCalendar;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SnowAlignmentCalendarTests {
    static final long D=Year.TICKS_A_DAY,START=269*D;
    static final int CELL=805;
    static final PlanetModel MODEL=new PlanetModel(847,
            new PlanetConfig(4096,32,8,.7,1,.45,63,PlanetConfig.Topology.BOUNDED,true));
    static final SurfaceSnowBudget.Policy POLICY=SurfaceSnowBudget.Policy.temperate();
    static final SeasonCalendar PLAY=SeasonCalendar.identity().forPlay(0);
    static final AtmosGrid GRID=AtmosGrid.of(MODEL.config);
    static final AtmosStatics STATICS=AtmosStatics.of(MODEL,GRID,AtmosTopology.of(GRID,MODEL.config));
    static final LedgerSnowForcing LEDGER=LedgerSnowForcing.of(STATICS,MODEL);
    final PrecipitationRouter router=PrecipitationRouter.ledgerFromZero(131);
    final PlanetSnowForcingAdapter adapter=new PlanetSnowForcingAdapter(MODEL,LEDGER,router,
            PlanetSnowForcingAdapter.TemperaturePolicy.surfaceMicroclimate());
    final PrecipitationLedger log=PrecipitationLedger.of(STATICS,MODEL,START);

    SnowAlignmentCalendarTests() {
        log.register("alignment",START);
    }

    private void add(int ticks,double temp,double solid) {
        for(int i=0;i<GRID.count();i++)log.store().addMeans(i,ticks,temp,.5,0,0,0,0);
        log.store().add(CELL,0,solid);
        assertNotNull(log.store().close(log.store().openStartTick()+ticks));
        router.bind(log.view(1,0));
    }

    private PlanetSnowForcingAdapter.PreparedDay alignedDay() {
        return adapter.prepareForAlignment(START,PLAY);
    }

    @Test void dayLengthSnowIsRetainedThroughTheActualPreJournalAlignment() {
        add((int)D,-12,7);
        var source=new SurfaceSnowOwnershipMigration.SparseSource(MODEL.fingerprint(),router.identity(),POLICY);
        var empty=SurfaceSnowBudget.initial(MODEL.fingerprint(),router.identity(),CELL,POLICY,START);
        var pack=new SurfaceSnowBudget.State(empty.sourceIdentity(),START,25,25,0,100,0);
        var known=LEDGER.lookup(router.slice(START)).day(CELL);
        assertTrue(known.meanSurfaceCelsius()<-2);
        var expected=SurfaceSnowBudget.advance(POLICY,pack,START+D,known.precipitation(),known.meanSurfaceCelsius()).state();
        var canopy=new FullFieldCanopyRunoffDay.Authority("test",MODEL.fingerprint(),router.identity());
        var boundary=START+D;
        var held=SurfaceRiverSliceRoute.dry(canopy,boundary,1200,
                SurfaceRiverSliceRoute.carry(canopy,boundary,null,MODEL.grid.count));
        var capture=new SurfaceSnowMigrationPlanRuntime.Capture(371,SurfaceRiverFlowModel.of(MODEL).router().empty(boundary),
                FullFieldCanopyRunoffSlice.encode(held.canopy()),Map.of(CELL,pack),
                new SurfaceSnowMarkerSavedData.State(MODEL.fingerprint(),Map.of()),adapter.checkpointSource(POLICY),
                source,canopy,4);
        var alignment=SurfaceSnowMigrationPlanRuntime.alignAsync(capture,t->alignedDay(),Runnable::run).join();
        assertTrue(alignment.complete());
        var after=alignment.cells().get(CELL);
        assertEquals(expected.storedSweMm(),after.storedSweMm(),1e-8);
        assertEquals(expected.cumulativeSnowfallSweMm(),after.cumulativeSnowfallSweMm(),1e-8);
        assertEquals(boundary,after.nextWeatherTick());
        assertSame(pack,capture.sparse().get(CELL));
    }

    @Test void coarseTailWeightsTemperatureByDurationAndWaterOnlyOnce() {
        add(1200,12,1);
        add(22800,-12,7);
        var a=LEDGER.lookup(router.slice(START)).day(CELL);
        var b=LEDGER.lookup(router.slice(START+1200)).day(CELL);
        var day=alignedDay().cell(CELL);
        assertEquals(8,day.precipitation().totalMm());
        assertEquals((a.meanSurfaceCelsius()+19*b.meanSurfaceCelsius())/20,day.meanSurfaceCelsius(),1e-9);
    }

    @Test void missingHistoryStaysDryOnTheCalendarWithTheOriginalSolarHours() {
        var dry=alignedDay().cell(CELL);
        double[] p=MODEL.grid.block(MODEL.grid.face(CELL),MODEL.grid.x(CELL),MODEL.grid.z(CELL));
        double expected=0;
        for(long t:new long[]{START+6000,START+18000})
            expected+=.5*SurfaceMicroclimate.sampleAtSeason(MODEL,p[0],p[1],t,0,PLAY.seasonTick(t),0,0).surfaceCelsius();
        assertEquals(0,dry.precipitation().totalMm());
        assertTrue(expected<0);
        assertEquals(expected,dry.meanSurfaceCelsius(),1e-9);
    }

    @Test void completeOrdinaryIntervalsKeepTheSameFingerprint() {
        for(int k=0;k<20;k++)add(1200,k-10,.25);
        assertEquals(20,adapter.ledgerSlicesOf(START));
        assertEquals(adapter.prepare(START).fingerprint(),alignedDay().fingerprint());
    }
}
