package org.realisticworldgen.fabric.mob;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.RiverFlowSample;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SalmonRestTests {
    private static final double CURRENT=.0731; // SMALL 847, upper reach 50239

    @Test void shortGravelBarsGetOneEarlyProbeAtEveryFishOffset() {
        int hold=SalmonRunGoal.HOLD_MIN,interval=SalmonRunGoal.LEAP_CHECK;
        for(int offset=0;offset<interval;offset++) {
            int early=0;
            for(int tick=0;tick<hold-1;tick++) {
                if((tick+offset)%interval!=0||!SalmonRunGoal.restProbeWindow(hold-tick)) continue;
                assertTrue(tick<interval);
                early++;
            }
            assertEquals(1,early);
        }
        assertTrue(SalmonRunGoal.restProbeWindow(1));
        assertFalse(SalmonRunGoal.restProbeWindow(hold+1));
        assertFalse(SalmonRunGoal.restProbeWindow(0));
    }

    // Final Small 847 terrain. A gravel lip occupies the two cells north of the fish.
    private static final BlockPos LIP=new BlockPos(-4393,101,4460);

    @Test void detourFindsTheRealOpeningButOnlySteersOneCell() {
        var p=LIP;
        var walls=Set.of(p.east(),p.north(),p.north(2));
        var water=Set.of(p.west(),p.west().north(),p.west().north(2),p.west().north(3),
            p.north(3),p.north(3).east());
        int[] steps={0};
        var step=SalmonRunGoal.aroundLip(p,p.north(9),walls::contains,(a,b)->{
            assertEquals(1,a.distManhattan(b));
            assertTrue(++steps[0]<=10);
            return water.contains(b);
        },(at,dir)->at.equals(p.north(3).east())&&dir==Direction.EAST);
        assertEquals(p.west(),step);
        assertEquals(8,steps[0]);
    }

    @Test void detourRejectsAnInterruptedOrNarrowBypass() {
        var p=LIP;
        var walls=Set.of(p.east(),p.north(),p.north(2));
        var water=Set.of(p.west(),p.west().north(),p.west().north(2),p.west().north(3),
            p.north(3),p.north(3).east());
        for(var closed:water)
            assertNull(SalmonRunGoal.aroundLip(p,p.north(9),walls::contains,
                (a,b)->water.contains(b)&&!b.equals(closed),(at,dir)->at.equals(p.north(3).east())));
    }

    @Test void noBendForOpenWaterUnknownHeadingOrAmbiguousWalls() {
        var p=LIP;
        for(var walls:List.of(Set.of(p.east()),Set.of(p.north()),Set.of(p.east(),p.north(),p.west())))
            assertNull(SalmonRunGoal.aroundLip(p,p.north(9),walls::contains,
                (a,b)->fail("no bypass"),(at,dir)->fail("no current probe")));
        for(var target:new BlockPos[]{null,p,p.north().east()})
            assertNull(SalmonRunGoal.aroundLip(p,target,q->fail("no wall probe"),
                (a,b)->fail("no bypass"),(at,dir)->fail("no current probe")));
    }

    @Test void noAdjacentTurnAtTheFlowingBarOrWhenTheLipIsTooLong() {
        var bar=new BlockPos(-4393,101,4457);
        assertNull(SalmonRunGoal.aroundLip(bar,bar.north(9),bar.south()::equals,
            (a,b)->true,(at,dir)->at.equals(bar.east())));
        for(var d:Direction.Plane.HORIZONTAL) {
            var side=d.getClockWise();
            var walls=Set.of(LIP.relative(d),LIP.relative(side));
            int[] probes={0};
            assertNull(SalmonRunGoal.aroundLip(LIP,LIP.relative(d,9),walls::contains,(a,b)->{
                assertTrue(++probes[0]<=10);
                return !walls.contains(b);
            },(p,dir)->p.equals(LIP.relative(d,4))));
            assertEquals(9,probes[0]); // first crossing meets the known wall
            assertEquals(LIP.relative(side.getOpposite()),SalmonRunGoal.aroundLip(LIP,LIP.relative(d,9),
                walls::contains,(a,b)->!walls.contains(b),(at,dir)->at.equals(LIP.relative(d,2))&&dir==side));
        }
    }

    @Test void exitNeedsRealOpposingCurrentAtBodyHeight() {
        var west=new RiverFlowSample(50491,-.9861F,.1660F,.06F,1,.06F,0,-1,0,0,100,101);
        assertTrue(SalmonRunGoal.exitCurrent(101,Direction.EAST,west));
        assertTrue(SalmonRunGoal.exitCurrent(100,Direction.EAST,west));
        assertFalse(SalmonRunGoal.exitCurrent(101,Direction.WEST,west));
        assertFalse(SalmonRunGoal.exitCurrent(101,Direction.NORTH,west));
        assertFalse(SalmonRunGoal.exitCurrent(102,Direction.EAST,west));
        assertFalse(SalmonRunGoal.exitCurrent(99,Direction.EAST,west));
        assertFalse(SalmonRunGoal.exitCurrent(101,Direction.EAST,null));
        var slack=new RiverFlowSample(50491,-1,0,.06F,0,0,0,-1,0,0,100,101);
        assertFalse(SalmonRunGoal.exitCurrent(101,Direction.EAST,slack));
    }

    private static SalmonSwim.Brain exhausted() {
        var brain=new SalmonSwim.Brain();
        double velocity=0,up=0,position=0;
        for(int tick=0;tick<400&&brain.vigour()>0;tick++) {
            double speed=brain.step(CURRENT,CURRENT,0,up);
            var move=SalmonSwim.tick(velocity,CURRENT,speed);
            velocity=move.velocity();
            up=move.displacement();
            position+=up;
        }
        assertTrue(position>15);
        assertEquals(0.0,brain.vigour());
        assertEquals(SalmonSwim.Gait.SEEK,brain.gait());
        return brain;
    }

    @Test void aRestedFishCanPushAgainWithoutARock() {
        var brain=exhausted();
        for(int i=0;i<SalmonRunGoal.HOLD_MIN;i++) brain.vigour(brain.vigour()+SalmonRunGoal.REST_GAIN);
        double recovered=brain.vigour();
        brain.resumeAfterRest(CURRENT);
        assertEquals(recovered,brain.vigour());
        var push=SalmonSwim.run(SalmonSwim.Lane.open(CURRENT),brain,0,30);
        assertTrue(push.end()>2);
        assertTrue(brain.vigour()<recovered);
    }

    @Test void noFreeBurstWhileTiredOrInAnImpassableChute() {
        var brain=exhausted();
        brain.vigour(SalmonSwim.Brain.FLOOR);
        brain.resumeAfterRest(CURRENT);
        assertEquals(SalmonSwim.Gait.SEEK,brain.gait());
        brain.vigour(1);
        brain.resumeAfterRest(SalmonSwim.BURST);
        assertEquals(SalmonSwim.Gait.SEEK,brain.gait());
        assertTrue(SalmonSwim.run(SalmonSwim.Lane.open(.22),brain,0,30).end()<0);
    }
}
