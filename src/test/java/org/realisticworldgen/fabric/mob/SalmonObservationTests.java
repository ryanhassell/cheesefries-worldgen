package org.realisticworldgen.fabric.mob;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.SalmonRunHotspots;
import org.realisticworldgen.fabric.SalmonRunHotspots.Kind;
import static org.junit.jupiter.api.Assertions.*;

class SalmonObservationTests {
    @Test void submergedAttemptsAndInterruptedLeapsLeaveNoFishingCue() {
        var river=new Object();
        var pool=new BlockPos(-4397,100,4454);
        var start=Vec3.atCenterOf(pool);
        for(var kind:Kind.values()) {
            var attempt=new SalmonRunGoal.Launch(kind,start,928);
            for(int dt=1;dt<=4;dt++) assertFalse(attempt.observe(river,928+dt,start,true,false));
        }
        assertEquals(0,SalmonRunHotspots.stored(river));
        var bank=new SalmonRunGoal.Launch(Kind.ROCK,start,940);
        assertTrue(bank.observe(river,941,start,false,true));
        assertTrue(bank.observe(river,942,start,false,false),"a bank flop is still part of the same attempt");
        var paused=new SalmonRunGoal.Launch(Kind.FALL,start,955);
        assertTrue(paused.observe(river,960,start,false,false));
        assertTrue(SalmonRunHotspots.recent(river,960).isEmpty());
        assertNull(SalmonRunHotspots.nearest(river,960,pool,20));
    }

    @Test void displacementCannotAdvertiseTheOriginalPoolOrReplayOnReturn() {
        var river=new Object();
        var start=new Vec3(-4396.75,100.75,4454.5);
        var pool=BlockPos.containing(start);
        for(var kind:Kind.values()) {
            var leap=new SalmonRunGoal.Launch(kind,start,928);
            assertTrue(leap.observe(river,929,start.add(32,1,0),false,false),"still airborne for landing");
            assertTrue(leap.observe(river,930,start.add(0,1,0),false,false));
        }
        var movedWet=new SalmonRunGoal.Launch(Kind.STEP,start,928);
        assertFalse(movedWet.observe(river,929,start.add(0,0,32),true,false));
        assertTrue(movedWet.observe(river,930,start.add(0,1,0),false,false));
        var above=new SalmonRunGoal.Launch(Kind.FALL,start,928);
        assertTrue(above.observe(river,932,start.add(0,4.01,0),false,false));
        assertEquals(0,SalmonRunHotspots.stored(river));
        assertNull(SalmonRunHotspots.nearest(river,932,pool,20));

        var local=new SalmonRunGoal.Launch(Kind.FALL,start,928);
        assertTrue(local.observe(river,932,start.add(.75,2.5,0),false,false));
        assertTrue(local.observe(river,933,start.add(1,3,0),false,false));
        assertEquals(1,SalmonRunHotspots.stored(river));
        assertEquals(new SalmonRunHotspots.Leap(932,pool.asLong(),Kind.FALL),
                SalmonRunHotspots.recent(river,933).getFirst());
    }

    @Test void threeRealBreachesCountOnceEachEvenWhenTheFishFallBack() {
        var river=new Object();
        var pool=new BlockPos(-4385,101,4453);
        var start=Vec3.atCenterOf(pool);
        long first=1118,tick=first;
        for(var kind:new Kind[]{Kind.FALL,Kind.ROCK,Kind.STEP}) {
            assertNull(SalmonRunHotspots.nearest(river,tick,pool,20));
            var leap=new SalmonRunGoal.Launch(kind,start,tick);
            for(int dt=1;dt<=3;dt++) assertFalse(leap.observe(river,tick+dt,start,true,false));
            assertTrue(leap.observe(river,tick+4,start,false,false));
            assertTrue(leap.observe(river,tick+5,start,false,false));
            assertTrue(leap.observe(river,tick+6,start,true,false));
            assertEquals(new SalmonRunHotspots.Leap(tick+4,pool.asLong(),kind),
                    SalmonRunHotspots.recent(river,tick+6).getLast());
            tick+=20;
        }
        assertEquals(3,SalmonRunHotspots.stored(river));
        assertEquals(pool,SalmonRunHotspots.nearest(river,tick,pool,20));
        assertNull(SalmonRunHotspots.nearest(river,first+4+SalmonRunHotspots.WINDOW,pool,20));
    }

    @Test void aHighJumpInThePoolOrIntoTheSheetDoesNotClearTheFall() {
        var lip=new BlockPos(-4,88,7);
        assertFalse(SalmonRunGoal.overLip(null,lip));
        assertFalse(SalmonRunGoal.overLip(lip,lip.below()));
        assertFalse(SalmonRunGoal.overLip(lip,lip.north().above(2)));
        assertFalse(SalmonRunGoal.overLip(lip,lip.east()));
        assertTrue(SalmonRunGoal.overLip(lip,lip));
        assertTrue(SalmonRunGoal.overLip(lip,lip.above()));
    }
}
