package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FlashFloodMotionTests {
    private record Body(int id) {}

    @Test void overlappingObserversCountEachBodyOncePerPass() {
        var body=new Body(42);
        var otherLevel=new Body(42);
        SlotCanyonFlood.Immersion exposure=null;
        for(int tick=5;tick<=100;tick+=5) {
            var pass=new FloodEffects.Pass<Body>();
            int pushes=0;
            for(int observer=0;observer<4;observer++) {
                if(!pass.enter(body,64,65.8,64,68)) continue;
                pushes++;
                exposure=SlotCanyonFlood.Immersion.next(exposure,tick);
            }
            assertEquals(1,pushes);
            assertEquals(tick,exposure.ticks());
            assertTrue(pass.enter(otherLevel,64,65.8,64,68));
        }
    }

    @Test void floodIsBoundedByBedAndSurface() {
        var pass=new FloodEffects.Pass<Body>();
        var body=new Body(1);
        assertFalse(pass.enter(body,59,60.8,64,65));
        assertFalse(pass.enter(body,62.2,64,64,65));
        assertFalse(pass.enter(body,65,66.8,64,65));
        assertTrue(pass.enter(body,64.99,66.79,64,65));
        assertTrue(pass.enter(new Body(2),63.9,64.1,64,65));
    }

    @Test void missingPassOrClockResetStartsANewBreath() {
        var submerged=new SlotCanyonFlood.Immersion(95,95);
        assertEquals(100,SlotCanyonFlood.Immersion.next(submerged,100).ticks());
        assertEquals(5,SlotCanyonFlood.Immersion.next(submerged,105).ticks());
        assertEquals(5,SlotCanyonFlood.Immersion.next(submerged,0).ticks());
    }
}
