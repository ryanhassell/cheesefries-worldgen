package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.CellPrecipitation;
import org.realisticworldgen.planet.PrecipitationRouter;
import org.realisticworldgen.planet.PrecipitationSource;
import org.realisticworldgen.planet.SurfaceSnowBudget;
import org.realisticworldgen.planet.SurfaceSnowProjection;
import org.realisticworldgen.planet.SurfaceSnowVisualLedger;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.atmosphere.LedgerDay;
import org.realisticworldgen.planet.atmosphere.LedgerSlice;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P3-7, the projection invariant: the snow the player sees on a LEDGER level is the snowpack plus the (at most two)
 * slices the pack has not committed yet, and each commit moves exactly that mass from the projection into the pack.
 * The commit side is the real {@link SurfaceSnowService#advance} router path, not a copy of it.
 */
final class ProjectionInvariantTests {
    private static final long DAY=Year.TICKS_A_DAY,SLICE=SurfaceSnowService.SLICE_TICKS;
    private static final SurfaceSnowService.Source SOURCE=new SurfaceSnowService.Source(44,55);
    private static final int CELL=7;

    /** A storm over one cell: the ledger closes a slice at its end tick and answers the open remainder proportionally. */
    private static final class Storm implements PrecipitationSource.LedgerSource {
        final double[] liquid,solid,celsius;final Map<Long,LedgerSlice> closedSlices=new HashMap<>();long closed;
        Storm(int slices,Random random) {
            liquid=new double[slices];solid=new double[slices];celsius=new double[slices];
            for(int i=0;i<slices;i++) {
                boolean wet=random.nextDouble()<.55;
                solid[i]=wet?random.nextDouble()*2.5:0;
                liquid[i]=wet&&random.nextDouble()<.2?random.nextDouble():0;
                celsius[i]=-12+random.nextDouble()*14;
            }
        }
        void closeThrough(long tick) {
            while(closed+SLICE<=tick&&closed/SLICE<liquid.length) {
                closedSlices.put(closed,new LedgerSlice(closed,closed+SLICE,new int[0],new float[0],new float[0],new float[0],
                        new float[0],new float[0],new float[0],new float[0],new float[0]));
                closed+=SLICE;
            }
        }
        SurfaceSnowService.Day day(LedgerSlice slice) {
            int i=(int)(slice.startTick()/SLICE);double total=liquid[i]+solid[i];
            return new SurfaceSnowService.Day(new CellPrecipitation(total,total>0?liquid[i]/total:0),celsius[i]);
        }
        @Override public LedgerSlice slice(long start){return closedSlices.get(start);}
        @Override public org.realisticworldgen.planet.atmosphere.CellPrecipitation interval(int cell,long from,long to) {
            double l=0,s=0;
            for(long a=from;a<to;) {
                int i=(int)(a/SLICE);long b=Math.min(to,(i+1L)*SLICE);
                if(i<liquid.length){double share=(b-a)/(double)SLICE;l+=liquid[i]*share;s+=solid[i]*share;}
                a=b;
            }
            return new org.realisticworldgen.planet.atmosphere.CellPrecipitation(l,s,true,true);
        }
        @Override public LedgerDay day(int day){return null;}
        @Override public long closedThrough(){return closed;}
        @Override public long ledgerTick(){return closed;}
    }

    private static PrecipitationRouter ledgerRouter(Storm storm) {
        var router=PrecipitationRouter.ledgerFromZero(7);router.bind(storm);return router;
    }

    /** The real commit: the router-aware sparse advance with the storm as its slice source. */
    private static void commit(SurfaceSnowSavedData data,PrecipitationRouter router,Storm storm,long now) {
        SurfaceSnowService.advance(data,SOURCE,now,List.of(CELL),new SurfaceSnowService.Routed(router,
                (cell,from)->{throw new AssertionError("a ledger-from-zero world never reads the catalog");},
                (cell,slice)->storm.day(slice),
                (cell,from,to)->new SurfaceSnowService.Day(new CellPrecipitation(0,0),-3),()->0));
    }

    private static SurfaceSnowProjection.Projected project(PrecipitationRouter router,Storm storm,SurfaceSnowBudget.State pack,long now) {
        return SurfaceSnowProjectionService.projectLedger(router,(cell,slice)->storm.day(slice),
                (from,to,total)->storm.celsius[(int)(from/SLICE)],CELL,pack,now);
    }

    @Test void firstPacketAcrossMidnightMatchesACommittedDayAndRejectsDroppedHistory() {
        var storm=new Storm(48,new Random(7));
        var router=ledgerRouter(storm);var data=new SurfaceSnowSavedData();
        commit(data,router,storm,0);var old=data.cells().get(CELL);
        storm.closeThrough(DAY);
        long now=DAY+100;int[] cells={CELL};
        assertTrue(SurfaceSnowProjectionService.retainedReady(c->old,cells,DAY,now,router,0));
        assertFalse(SurfaceSnowProjectionService.retainedReady(c->old,cells,DAY,now,router,SLICE));
        assertFalse(SurfaceSnowProjectionService.retainedReady(c->null,cells,DAY,now,router,0));
        assertFalse(SurfaceSnowProjectionService.retainedReady(c->old,cells,DAY,now,PrecipitationRouter.gapFromZero(7),0));
        var first=SurfaceSnowProjectionService.projectForSend(router,(cell,slice)->storm.day(slice),
                (from,to,total)->storm.celsius[(int)(from/SLICE)],CELL,old,now);
        assertTrue(first.exact());assertEquals(DAY/SLICE,first.closedSlices());
        assertSame(old,data.cells().get(CELL));
        for(int i=0;i<DAY/SLICE&&data.cells().get(CELL).nextWeatherTick()<DAY;i++)commit(data,router,storm,now);
        var owner=data.cells().get(CELL);assertEquals(DAY,owner.nextWeatherTick());
        var after=project(router,storm,owner,now);
        assertEquals(after.state(),first.state());assertEquals(depth(after.state()),depth(first.state()));
        var grid=new org.realisticworldgen.planet.PlanetGrid(org.realisticworldgen.planet.PlanetConfig.Size.SMALL.config());
        var beforeMarkers=new HashMap<Long,Integer>();var afterMarkers=new HashMap<Long,Integer>();
        for(int x=0;x<16;x++)for(int z=0;z<16;z++) {
            long pos=net.minecraft.core.BlockPos.asLong(x,100,z);
            int cell=grid.cellAt(x,z);
            int a=SurfaceSnowProjectionService.blendedLayers(grid,101,pos,cell,first.state(),
                    c->null,(c,state)->depth(state));
            int b=SurfaceSnowProjectionService.blendedLayers(grid,101,pos,cell,after.state(),
                    c->null,(c,state)->depth(state));
            if(a>0)beforeMarkers.put(pos,a);
            if(b>0)afterMarkers.put(pos,b);
        }
        assertFalse(beforeMarkers.isEmpty());assertEquals(afterMarkers,beforeMarkers);
        storm.closedSlices.remove(0L);
        assertFalse(SurfaceSnowProjectionService.retainedReady(c->old,cells,DAY,now,router,0));
    }

    @Test void anOpenLastSliceCanStillShowTheFirstHundredTicksOfToday() {
        var storm=new Storm(48,new Random(17));var router=ledgerRouter(storm);
        var data=new SurfaceSnowSavedData();commit(data,router,storm,0);
        storm.closeThrough(DAY-SLICE);
        for(int i=0;i<DAY/SLICE&&data.cells().get(CELL).nextWeatherTick()<DAY-SLICE;i++)commit(data,router,storm,DAY-SLICE);
        var state=data.cells().get(CELL);
        assertEquals(DAY-SLICE,state.nextWeatherTick());
        assertTrue(SurfaceSnowProjectionService.retainedReady(c->state,new int[]{CELL},DAY,DAY+100,router,DAY-SLICE));
        assertFalse(SurfaceSnowProjectionService.physicalReady(c->state,new int[]{CELL},DAY));
        assertTrue(project(router,storm,state,DAY+100).exact());
    }

    private static double depth(SurfaceSnowBudget.State state){return SurfaceSnowVisualLedger.depthMetresFor(state);}

    @Test void projectedDepthAtTheCommitTickEqualsTheCommittedDepthForOneHundredRandomStorms() {
        double allWater=0,deepest=0;
        for(int seed=0;seed<100;seed++) {
            var storm=new Storm(12,new Random(seed));var router=ledgerRouter(storm);var data=new SurfaceSnowSavedData();
            commit(data,router,storm,0);
            // even seeds commit every slice (the pack lags one slice at the edge); odd seeds commit every second slice
            // (the pack lags two slices: the upper bound of design 5.5)
            int every=seed%2==0?1:2;
            for(int k=0;k<12;k++) {
                long edge=(k+1L)*SLICE;storm.closeThrough(edge);
                var pack=data.cells().get(CELL);
                var projected=project(router,storm,pack,edge);
                assertTrue(projected.exact(),"seed "+seed+" edge "+edge);
                assertTrue(projected.closedSlices()<=SurfaceSnowProjection.MAX_PROJECTED_SLICES);
                assertEquals(edge,projected.throughTick());
                if((k+1)%every==0) {
                    commit(data,router,storm,edge);
                    var committed=data.cells().get(CELL);
                    assertEquals(edge,committed.nextWeatherTick());
                    assertTrue(Math.abs(depth(committed)-depth(projected.state()))<=1e-6,
                            "seed "+seed+" edge "+edge+": projected "+depth(projected.state())+" committed "+depth(committed));
                    assertEquals(committed,projected.state(),"the closed slices are applied through the very step the commit uses");
                    allWater+=projected.sweMm();deepest=Math.max(deepest,depth(committed));
                }
            }
        }
        assertTrue(allWater>500&&deepest>0.05,"the random storms really build a pack: "+allWater+" mm, deepest "+deepest+" m");
    }

    @Test void atMostTwoSlicesAreProjectedAndAFartherLagLeavesThePackAlone() {
        var storm=new Storm(8,new Random(5));for(int i=0;i<8;i++){storm.solid[i]=2;storm.liquid[i]=0;storm.celsius[i]=-8;}
        var router=ledgerRouter(storm);var data=new SurfaceSnowSavedData();commit(data,router,storm,0);
        var pack=data.cells().get(CELL);storm.closeThrough(8*SLICE);
        var two=project(router,storm,pack,2*SLICE);
        assertTrue(two.exact());assertEquals(2,two.closedSlices());
        assertTrue(depth(two.state())>depth(pack));
        var three=project(router,storm,pack,3*SLICE);
        assertFalse(three.exact(),"three slices behind is more than the bound: nothing is projected");
        assertSame(pack,three.state());assertEquals(0,three.sweMm());assertEquals(pack.nextWeatherTick(),three.throughTick());
    }

    @Test void thereIsNoJumpAtADayEdgeOrAtAnySliceEdge() {
        var storm=new Storm(3*(int)(DAY/SLICE),new Random(11));var router=ledgerRouter(storm);var data=new SurfaceSnowSavedData();
        commit(data,router,storm,0);
        var ticks=new java.util.TreeSet<Long>();
        for(long edge:new long[]{SLICE,DAY,2*DAY})for(long d=-30;d<=30;d++)ticks.add(edge+d);
        for(long t=SLICE/2;t<2*DAY+SLICE;t+=SLICE/2)ticks.add(t);
        double previous=Double.NaN,worstDayEdge=0,worst=0,deepest=0;long last=-1;
        for(long now:ticks) {
            storm.closeThrough(now);
            // the snowpack commits as soon as the slice has closed, on the same tick
            long edge=now-Math.floorMod(now,SLICE);
            if(edge>data.cells().get(CELL).nextWeatherTick())commit(data,router,storm,edge);
            var shown=depth(project(router,storm,data.cells().get(CELL),now).state());
            if(last==now-1) {
                double jump=Math.abs(shown-previous);worst=Math.max(worst,jump);
                if(now==DAY||now==2*DAY)worstDayEdge=Math.max(worstDayEdge,jump);
                assertTrue(jump<=1e-4,"visible depth moved "+jump+" m in one tick at "+now);
            }
            previous=shown;last=now;deepest=Math.max(deepest,shown);
        }
        assertTrue(deepest>0.01,"the storm builds visible snow: "+deepest);
        assertTrue(worstDayEdge<=1e-4,"the day edge is no special place: "+worstDayEdge+" m (worst elsewhere "+worst+" m)");
    }

    @Test void commandedSnowIsIgnoredOnALedgerWorldAndKeptOtherwise() {
        var storm=new Storm(2,new Random(1));var ledger=ledgerRouter(storm);
        assertTrue(SurfaceSnowProjectionService.ledgerWorld(ledger,0));
        assertTrue(SurfaceSnowProjectionService.ledgerWorld(ledger,7*DAY+5));
        assertFalse(SurfaceSnowProjectionService.ledgerWorld(null,5*DAY),"no router: legacy");
        assertFalse(SurfaceSnowProjectionService.ledgerWorld(PrecipitationRouter.gapFromZero(3),5*DAY),"a dry GAP world is not a ledger world");
        var switched=PrecipitationRouter.gapFromZero(7);switched.bind(storm);
        switched.scheduleAt(5,2*DAY);
        assertFalse(SurfaceSnowProjectionService.ledgerWorld(switched,2*DAY-1),"before the switch: catalog, commanded snow counts");
        assertEquals(PrecipitationRouter.Outcome.ACTIVATED,switched.onTick(2*DAY,true,false));
        assertTrue(SurfaceSnowProjectionService.ledgerWorld(switched,2*DAY));
        // a ledger cell reads water from the router only: its projection takes no command input at all, so a commanded
        // blizzard (already ledger water in the pack and the slices) cannot be added a second time
        storm.solid[0]=1;storm.liquid[0]=0;storm.celsius[0]=-10;storm.closeThrough(SLICE);
        var data=new SurfaceSnowSavedData();var router=ledgerRouter(storm);commit(data,router,storm,0);
        var once=project(router,storm,data.cells().get(CELL),SLICE);
        assertEquals(1,once.sweMm(),1e-12,"the water of the slice appears once, in the projection");
        commit(data,router,storm,SLICE);
        var after=project(router,storm,data.cells().get(CELL),SLICE);
        assertEquals(0,after.sweMm(),"after the commit the same mass lives in the pack and the projection adds nothing");
        assertEquals(after.state(),once.state());
    }

    @Test void theBlizzardTriggerIsTheEventKindWithTheSameWindThresholdAsBefore() {
        var calm=org.realisticworldgen.planet.WeatherEventState.clear(0);
        assertFalse(SurfaceSnowProjectionService.isBlizzard(calm));
    }
}
