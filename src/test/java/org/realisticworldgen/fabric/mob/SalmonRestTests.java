package org.realisticworldgen.fabric.mob;

import org.junit.jupiter.api.Test;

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
