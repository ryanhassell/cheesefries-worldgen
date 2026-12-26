package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.DryWashSurge;
import org.realisticworldgen.planet.FlashFloodTrigger;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetGrid;
import org.realisticworldgen.planet.PrecipitationRouter;
import org.realisticworldgen.planet.PrecipitationSource;
import org.realisticworldgen.planet.atmosphere.CellPrecipitation;
import org.realisticworldgen.planet.atmosphere.LedgerDay;
import org.realisticworldgen.planet.atmosphere.LedgerSlice;

import static org.junit.jupiter.api.Assertions.*;

class DryWashWarningTests {
    private static final PlanetConfig CONFIG=new PlanetConfig(8192,128,32,.70,1,.45,63,PlanetConfig.Topology.BOUNDED,true);
    private static final PlanetGrid GRID=new PlanetGrid(CONFIG);

    @Test void timedCatchmentWarnsOnceBeforeCarryEvenWhenTheCentreCellIsDry() {
        var router=PrecipitationRouter.ledgerFromZero(1);
        // Six of the nine catchment cells receive rain. The centre is dry.
        double[] rates={.006,.006,.006};
        rates[GRID.cellAt(0,0)%3]=0;
        router.bind(new SlotCanyonFloodTriggerTests.WetLedger(1200,rates));
        Long last=null;
        int count=0,firstPush=-1;
        for(int tick=0;tick<=800;tick+=DryWashFlood.EVERY) {
            // Hold the physical clock inside the warning window for 100 server ticks.
            int age=tick<300?tick:Math.max(300,tick-100);
            var w=DryWashFlood.ledgerWash(GRID,CONFIG,router,1200+age).storm(0,0,25000+tick);
            var s=w.storm();
            double depth=DryWashSurge.level(w.rate(),s.age(),s.raining(),s.since());
            if(DryWashFlood.approaching(w)&&!DryWashFlood.recent(s.now(),last)) {
                count++;
                last=s.now();
                assertEquals(0,depth);
                assertEquals(0,DryWashSurge.roar(depth,0));
            }
            if(firstPush<0&&DryWashSurge.carry(true,false,depth,0,depth,new double[]{1,0})!=null) firstPush=age;
        }
        assertEquals(1,count);
        assertEquals(1500L,last.longValue());
        assertTrue(firstPush>DryWashSurge.LAG&&firstPush<500);
    }

    @Test void onlyMeasuredRainCanEstablishTheWarningTime() {
        int[] cells=DryWashSurge.catchment(GRID,0,0);
        assertEquals(9,cells.length);
        // Same water in every case. Three measured cells at .006 reach .002 over all
        // nine. Two do not. Later fully timed rain must not certify an earlier estimate.
        for(int measured:new int[]{0,2,3,9}) {
            var router=PrecipitationRouter.ledgerFromZero(1);
            router.bind(new PrecipitationSource.LedgerSource() {
                public LedgerSlice slice(long tick) {return null;}
                public LedgerDay day(int day) {return null;}
                public long closedThrough() {return 0;}
                public long ledgerTick() {return 400;}
                public CellPrecipitation interval(int cell,long from,long to) {
                    int i=java.util.Arrays.binarySearch(cells,cell);
                    assertTrue(i>=0);
                    return new CellPrecipitation(.006*(to-from),0,true,from>=100||i<measured);
                }
            });
            var wash=DryWashFlood.ledgerWash(GRID,CONFIG,router,300).storm(0,0,7000);
            assertEquals(0,wash.storm().began());
            assertEquals(.006,wash.rate(),1e-12);
            assertTrue(DryWashFlood.approaching(wash));
            assertEquals(measured>=3,DryWashFlood.confirmedStart(router,GRID,0,0,wash.storm()));
            assertTrue(DryWashFlood.confirmedStart(null,GRID,0,0,wash.storm()));
            router.bind(null);
            assertFalse(DryWashFlood.confirmedStart(router,GRID,0,0,wash.storm()));
        }
    }

    @Test void noLateStaleOrEstimatedSignal() {
        assertFalse(DryWashFlood.approaching(DryWashFlood.WashStorm.none(300,true)));
        assertFalse(DryWashFlood.approaching(new DryWashFlood.WashStorm(FlashFloodTrigger.uniform(5,0,1200,300),.004)));
        assertFalse(DryWashFlood.approaching(new DryWashFlood.WashStorm(new FlashFloodTrigger.Storm(true,false,0,260,300,true),.004)));
        for(int age:new int[]{0,299,380,420,600,6400})
            assertFalse(DryWashFlood.approaching(new DryWashFlood.WashStorm(new FlashFloodTrigger.Storm(true,true,0,0,age,true),.004)));
        assertTrue(DryWashFlood.recent(301L,300L));
        assertFalse(DryWashFlood.recent(900L,300L));
    }

    @Test void onlyTheBedAtRiskNotGroundBelowTheRoofOrTheBank() {
        assertTrue(DryWashFlood.exposed(80,80,.002));
        assertFalse(DryWashFlood.exposed(76,80,.008));
        assertFalse(DryWashFlood.exposed(80.5,80,.002));
        assertFalse(DryWashFlood.exposed(81,80,.008));
    }

    @Test void onlyTryAnAlternateBedInANearLevelView() {
        assertTrue(DryWashFlood.useBend(0));
        assertTrue(DryWashFlood.useBend(30));
        assertFalse(DryWashFlood.useBend(80));
        assertFalse(DryWashFlood.useBend(-60));
    }
}
