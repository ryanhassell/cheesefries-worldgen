package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.FlashFloodTrigger;
import org.realisticworldgen.planet.PrecipitationRouter;
import org.realisticworldgen.planet.PrecipitationSource;
import org.realisticworldgen.planet.atmosphere.LedgerDay;
import org.realisticworldgen.planet.atmosphere.LedgerSlice;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetGrid;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SlotCanyons;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/** P3-9: the slot-canyon flood's catchment seam and its toggle, without a running game. */
class SlotCanyonFloodTriggerTests {
    private static final PlanetConfig WRAPPED=
            new PlanetConfig(8192,128,32,.70,1,.45,63,PlanetConfig.Topology.WRAPPED,true);
    private static final PlanetConfig BOUNDED=
            new PlanetConfig(8192,128,32,.70,1,.45,63,PlanetConfig.Topology.BOUNDED,true);

    /** A real canyon from a real model: the first head of the first preset that holds one. */
    private static SlotCanyons.Canyon canyon() {
        for(var size:List.of(PlanetConfig.Size.SMALL,PlanetConfig.Size.MEDIUM)) {
            var model=new PlanetModel(847,size.config());
            var slots=SlotCanyons.of(model);
            for(int i=0;i<model.grid.count;i++) {
                if(!slots.isHead(i)) continue;
                var c=slots.canyonFromHead(i);
                if(c!=null) return c;
            }
        }
        fail("no slot canyon on SMALL or MEDIUM");
        return null;
    }

    @Test void catalogLevelsUseTheLegacySeamAndLedgerLevelsTheBoundOne() {
        var legacy=new CatchmentRainStub();
        var ledger=new CatchmentRainStub();
        // Nothing bound for this level (the default, and every CATALOG level): the legacy supplier answers.
        assertSame(legacy,SlotCanyonFlood.choose(level->null,null,()->legacy));
        // A LEDGER level: the bound seam answers and the legacy supplier is never consulted.
        var asked=new AtomicInteger();
        assertSame(ledger,SlotCanyonFlood.choose(level->ledger,null,()->{asked.incrementAndGet();return legacy;}));
        assertEquals(0,asked.get());
        // Rebinding to null restores the unbound default, which answers null for every level.
        SlotCanyonFlood.bindLedgerRain(null);
    }

    @Test void theLegacySeamIsRainAtTheCanyonHeadWithTheOldPerStormTimeline() {
        var canyon=canyon();
        double[] rain={0};
        var seen=new ArrayList<double[]>();
        var legacy=new SlotCanyonFlood.LegacyCatchmentRain((x,z)->{seen.add(new double[]{x,z});return rain[0];});
        assertFalse(legacy.storm(canyon,100).exists(),"clear sky");
        rain[0]=.31;
        var began=legacy.storm(canyon,200);
        assertTrue(began.raining());assertEquals(200,began.began());assertEquals(0,began.age());
        assertEquals(300,legacy.storm(canyon,500).age());
        rain[0]=.3;   // not above the threshold
        var stopped=legacy.storm(canyon,600);
        assertFalse(stopped.raining());assertEquals(600,stopped.stopped());assertEquals(200,stopped.began());
        assertEquals(100,legacy.storm(canyon,700).since());
        rain[0]=.9;
        var again=legacy.storm(canyon,800);
        assertTrue(again.raining());assertEquals(800,again.began(),"a new storm, not the old one resumed");
        for(var at:seen) {assertEquals(canyon.headX,at[0],0);assertEquals(canyon.headZ,at[1],0);}
        // The flood rule is untouched: nothing at the head until LAG has passed.
        assertEquals(0,SlotCanyons.flood(canyon,0,SlotCanyons.LAG,true,0).level(),0);
    }

    @Test void pushEnabledDefaultsToTrueAndFollowsItsBinding() {
        try {
            assertTrue(FloodToggles.pushEnabled(null),"the default is the old behaviour");
            FloodToggles.bindPush(level->false);
            assertFalse(FloodToggles.pushEnabled(null),"off means roar and spray only");
            FloodToggles.bindPush(level->{throw new IllegalStateException("broken binding");});
            assertTrue(FloodToggles.pushEnabled(null),"a broken binding never switches a hazard off by accident");
        } finally {
            FloodToggles.bindPush(null);
        }
        assertTrue(FloodToggles.pushEnabled(null));
    }

    @Test void theCatchmentIs49CellsAndOnAWrappedTwinReadsTheSameCellsAcrossTheSeam() {
        int n=WRAPPED.resolution();
        var grid=new PlanetGrid(WRAPPED);
        double side=WRAPPED.side(),cell=side/n;
        // A head in the last column (x = n-1), mid map: its window runs across the east seam to x = 0..2.
        double eastX=side/2-cell/2,z=0;
        int[] edge=FlashFloodTrigger.catchment(grid,WRAPPED,eastX,z);
        assertEquals(FlashFloodTrigger.CATCHMENT_CELLS,edge.length);
        assertEquals(49,new TreeSet<>(toList(edge)).size());
        int head=grid.cellAt(eastX,z);
        assertEquals(n-1,grid.x(head));
        var xs=new TreeSet<Integer>();
        for(int c:edge) xs.add(c%n);
        assertEquals(new TreeSet<>(List.of(0,1,2,n-4,n-3,n-2,n-1)),xs,"x spans the seam: n-4..n-1 and 0..2");
        // The same head one world period to the west reads exactly the same cells.
        assertArrayEquals(edge,FlashFloodTrigger.catchment(grid,WRAPPED,eastX-side,z));
        // And the western twin: a head in column 0 reads n-3..n-1 as well as 0..3.
        int[] west=FlashFloodTrigger.catchment(grid,WRAPPED,-side/2+cell/2,z);
        assertEquals(49,west.length);
        var wx=new TreeSet<Integer>();
        for(int c:west) wx.add(c%n);
        assertEquals(new TreeSet<>(List.of(n-3,n-2,n-1,0,1,2,3)),wx);
        // A BOUNDED plane has no far side: the window is cut at the edge.
        int[] cut=FlashFloodTrigger.catchment(new PlanetGrid(BOUNDED),BOUNDED,eastX,z);
        assertEquals(4*7,cut.length);
        for(int c:cut) assertTrue(c%n>=n-4);
        // Interior: the full 49, centred.
        assertEquals(49,FlashFloodTrigger.catchment(grid,WRAPPED,0.5,0.5).length);
    }

    @Test void theRingBackedSeamReadsTheCatchmentCellsAndFallsBackToTheSlice() {
        var canyon=canyon();
        var grid=new PlanetGrid(WRAPPED);
        var asked=new ArrayList<int[]>();
        var ring=new ArrayList<FlashFloodTrigger.Step>();
        for(int i=0;i<6;i++) ring.add(new FlashFloodTrigger.Step(i*100L,(i+1)*100L,i<2?0:.4));
        boolean[] covered={true};
        var seam=new SlotCanyonFlood.RingCatchmentRain(grid,WRAPPED,new SlotCanyonFlood.RingCatchmentRain.Source() {
            @Override public List<FlashFloodTrigger.Step> steps(int[] cells,long now) {asked.add(cells);return covered[0]?ring:null;}
            @Override public double[] slice(int[] cells,long now) {return new double[]{3,0,1200};}
        });
        var timed=seam.storm(canyon,600);
        assertTrue(timed.timed());assertEquals(200,timed.began());assertEquals(400,timed.age());
        covered[0]=false;
        var untimed=seam.storm(canyon,600);
        assertFalse(untimed.timed());assertTrue(untimed.raining());assertEquals(0,untimed.began());
        assertEquals(49,asked.get(0).length);
        assertTrue(Arrays.equals(asked.get(0),seam.cells(canyon)));
    }

    /** P3-11: the router's per-step (100-tick) ring, the open step as far as now, and the slice stand-in kept for no coverage. */
    @Test void theRouterRingReadsHundredTickStepsAndTheOpenStepUpToNow() {
        var router=PrecipitationRouter.ledgerFromZero(3);
        router.bind(new WetLedger(0,.004,.002));
        var source=new SlotCanyonFlood.RouterRingSource(router);
        int[] cells={0,1};
        var steps=source.steps(cells,4250);
        assertEquals(43,steps.size());
        assertEquals(0,steps.get(0).startTick());assertEquals(100,steps.get(0).endTick());
        assertEquals(.3,steps.get(0).meanLiquidMm(),1e-9);
        var open=steps.get(42);
        assertEquals(4200,open.startTick());assertEquals(4250,open.endTick());
        assertEquals(.15,open.meanLiquidMm(),1e-9);
        // the ring is the last 6,400 ticks only
        var late=source.steps(cells,9000);
        assertEquals(9000-6400,late.get(0).startTick());
        // the slice stand-in is still there for a catchment the ring cannot cover
        var slice=source.slice(cells,3*1200+600);
        assertEquals(3600,slice[1],0);assertEquals(4800,slice[2],0);
        assertEquals(3.6,slice[0],1e-9);
    }

    /** The surge must not wait for the slice to close: rain that starts mid-slice is seen at its 100-tick step. */
    @Test void theRouterRingStartsTheStormAtTheStepTheRainStartsInNotTheSliceStart() {
        var router=PrecipitationRouter.ledgerFromZero(3);
        router.bind(new WetLedger(2500,.004,.002));
        var source=new SlotCanyonFlood.RouterRingSource(router);
        var steps=source.steps(new int[]{0,1},2700);
        var storm=FlashFloodTrigger.evaluate(steps,2700);
        assertTrue(storm.exists());assertTrue(storm.raining());assertTrue(storm.timed());
        assertEquals(2500,storm.began());assertEquals(200,storm.age());
        // and within the open step, before it even closes
        var early=FlashFloodTrigger.evaluate(source.steps(new int[]{0,1},2540),2540);
        assertTrue(early.exists());assertEquals(2500,early.began());
        // the memoized closed steps stay right as the clock moves on
        var later=FlashFloodTrigger.evaluate(source.steps(new int[]{0,1},3000),3000);
        assertEquals(2500,later.began());assertEquals(500,later.age());
    }

    @Test void aCatalogRouterOrACubeGivesTheRouterRingNoAnswer() {
        var fresh=PrecipitationRouter.gapFromZero(3);
        assertNull(new SlotCanyonFlood.RouterRingSource(fresh).steps(new int[]{0,1},4200));
        assertNull(new SlotCanyonFlood.RouterRingSource(fresh).slice(new int[]{0,1},4200));
        var ledger=PrecipitationRouter.ledgerFromZero(3);
        ledger.bind(new WetLedger(0,.004,.002));
        assertNull(new SlotCanyonFlood.RouterRingSource(ledger).steps(new int[0],4200));
        assertNull(new SlotCanyonFlood.RouterRingSource(ledger).slice(new int[0],4200));
    }

    /** A ledger that delivers {@code perTick[cell % n]} mm a tick from {@code wetFrom} on, and nothing before it. */
    static final class WetLedger implements PrecipitationSource.LedgerSource {
        private final long wetFrom;
        private final double[] perTick;
        WetLedger(long wetFrom,double... perTick) {this.wetFrom=wetFrom;this.perTick=perTick;}
        @Override public LedgerSlice slice(long sliceStartTick) {return null;}
        @Override public org.realisticworldgen.planet.atmosphere.CellPrecipitation interval(int cell,long from,long to) {
            double mm=from>=wetFrom?perTick[cell%perTick.length]*(to-from):0;
            return new org.realisticworldgen.planet.atmosphere.CellPrecipitation(mm,0,true,true);
        }
        @Override public LedgerDay day(int weatherDay) {return null;}
        @Override public long closedThrough() {return -1;}
        @Override public long ledgerTick() {return -1;}
    }

    private static List<Integer> toList(int[] a) {var l=new ArrayList<Integer>();for(int v:a) l.add(v);return l;}

    private static final class CatchmentRainStub implements SlotCanyonFlood.CatchmentRain {
        @Override public FlashFloodTrigger.Storm storm(SlotCanyons.Canyon canyon,long now) {return FlashFloodTrigger.Storm.none(now,true);}
    }

    @Test void theLegacyRainOperatorDoesNotKeepItsSubjectAlive() {
        Object subject=new Object();
        var op=SlotCanyonFlood.weakRain(subject,(t,x,z)->.5);
        assertEquals(.5,op.applyAsDouble(0,0),0,"reads while the subject lives");
        subject=null;
        double got=.5;
        for(int i=0;i<50&&got!=0;i++) {System.gc();got=op.applyAsDouble(0,0);}
        assertEquals(0,got,0,"answers 0 once the subject is collected");
    }
}
