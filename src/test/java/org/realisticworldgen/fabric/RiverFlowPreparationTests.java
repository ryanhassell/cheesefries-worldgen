package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.RiverFlowChunk;

import static org.junit.jupiter.api.Assertions.*;

class RiverFlowPreparationTests {
    @Test void aPendingBendIsDifferentFromAPreparedEmptyChunk() {
        var engine=new RiverFlowField.Engine(false);
        var field=new RiverFlowField.Field(engine,null,0);
        int x=-349,z=-245;
        assertFalse(field.preparing(x,z));
        field.loaded.add(RiverFlowField.pack(x,z));
        assertTrue(field.preparing(x,z));
        assertFalse(field.preparing(x+1,z));
        field.accept(x,z,RiverFlowChunk.empty(x,z,0),1);
        assertFalse(field.preparing(x,z));
        field.onUnload(x,z);
        assertFalse(field.preparing(x,z));
        field.close();
        assertFalse(field.preparing(x,z));
        assertEquals(0,engine.queued());
    }
}
