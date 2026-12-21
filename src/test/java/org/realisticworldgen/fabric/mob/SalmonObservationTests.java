package org.realisticworldgen.fabric.mob;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SalmonObservationTests {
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
