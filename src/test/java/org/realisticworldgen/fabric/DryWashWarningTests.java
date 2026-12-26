package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.DryWashSurge;
import org.realisticworldgen.planet.FlashFloodTrigger;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetGrid;
import org.realisticworldgen.planet.PrecipitationRouter;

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
