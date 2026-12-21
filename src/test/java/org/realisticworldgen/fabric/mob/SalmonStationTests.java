package org.realisticworldgen.fabric.mob;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.realisticworldgen.fabric.mob.SalmonRunGoal.Stage;
import static org.realisticworldgen.fabric.mob.SalmonStation.Motion;

class SalmonStationTests {
    @Test void onlyLiveSwimsSupplyAnOtterCue() {
        for(var stage:Stage.values()) {
            var expected=switch(stage) {
                case HOLD -> Motion.HOLD;
                case PUSH -> Motion.PUSH;
                default -> Motion.NONE;
            };
            assertEquals(expected,SalmonRunGoal.station(stage,true,false));
            assertEquals(Motion.NONE,SalmonRunGoal.station(stage,false,false));
            assertEquals(Motion.NONE,SalmonRunGoal.station(stage,true,true));
        }
    }

    @Test void missingGoalCannotReportTheDefaultHold() {
        assertEquals(Motion.NONE,SalmonRunGoal.station(null));
    }
}
