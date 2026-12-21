package org.realisticworldgen.fabric.mob;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.mob.SalmonRunGoal.*;
import static org.realisticworldgen.fabric.mob.SalmonSwim.Gait;

class SalmonPodTests {
    @Test void aLeaderCanStopInThePoolOrBehindARock() {
        assertTrue(podPause(Stage.HOLD,Gait.CRUISE,Gait.BURST,4,.03));
        assertFalse(podPause(Stage.PUSH,Gait.CRUISE,Gait.BURST,4,.03));
        assertFalse(podPause(Stage.PUSH,Gait.BURST,Gait.BURST,4,.03));
        assertFalse(podPause(Stage.PUSH,Gait.SEEK,Gait.BURST,4,.03));
        for(var stage:new Stage[]{Stage.LEAP,Stage.GRAVEL,Stage.GUARD,Stage.SPENT})
            assertFalse(podPause(stage,Gait.HOLD,Gait.CRUISE,4,.03));
    }

    @Test void aRockSheltersBothFishOnlyUntilTheLeaderBurstsOut() {
        var lead=new SalmonSwim.Brain();
        double shelter=SalmonSwim.effective(.18,1);
        int held=0;
        for(int tick=0;tick<SalmonSwim.HOLD_MAX;tick++) {
            lead.step(.18,shelter,1,0);
            if(!podPause(Stage.PUSH,lead.gait(),Gait.CRUISE,4,shelter)) break;
            held++;
        }
        assertEquals(SalmonSwim.HOLD_MIN-1,held);
        assertEquals(Gait.BURST,lead.gait());
    }

    @Test void aFishInTheChuteMustReachItsOwnRefugeAndFinishItsOwnRest() {
        assertFalse(podPause(Stage.HOLD,Gait.CRUISE,Gait.BURST,4,.18));
        assertFalse(podPause(Stage.HOLD,Gait.CRUISE,Gait.HOLD,4,.036));
        assertTrue(podPause(Stage.HOLD,Gait.CRUISE,Gait.BURST,4,.036));
        assertFalse(podPause(Stage.HOLD,Gait.CRUISE,Gait.CRUISE,36,.03));
        assertTrue(podPause(Stage.HOLD,Gait.CRUISE,Gait.CRUISE,35,SalmonSwim.HARD));
    }

    @Test void independentDelayWouldLoseThePodOnTheSameCurrent() {
        // Two fish two blocks apart. The first leaves just after the other settles.
        // An old 240-tick draw is within the 120..419 range for a pool rest.
        var lane=SalmonSwim.Lane.open(.03);
        double lead=SalmonSwim.run(lane,new SalmonSwim.Brain(),2,240).end();
        assertTrue(lead>POD_LOSE);
        assertFalse(podPause(Stage.PUSH,Gait.CRUISE,Gait.CRUISE,4,.03));
        double member=SalmonSwim.run(lane,new SalmonSwim.Brain(),0,238).end();
        assertTrue(lead-member>1.9&&lead-member<2.2);
    }
}
