package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HazardMarkerTests {
    @Test void playerAndStormRemainDistinctEvenAtTouchdown() {
        for(int dx=-20;dx<=20;dx++) for(int dy=-20;dy<=20;dy++) {
            int y=HazardMarker.calloutY(100+dx,100+dy,100,100,200);
            assertEquals(dy>0?124:76,y);
        }
    }
    @Test void neverInventAHazardBeyondTheViewOrMoveAnUnrelatedOne() {
        assertEquals(-1,HazardMarker.calloutY(80,-1,80,1,200));
        assertEquals(200,HazardMarker.calloutY(80,200,80,194,200));
        assertEquals(100,HazardMarker.calloutY(121,100,100,100,200));
        assertEquals(79,HazardMarker.calloutY(99,79,100,100,200));
    }
    @Test void preferTheOtherSideAtCompassAndMapEdges() {
        assertEquals(39,HazardMarker.calloutY(60,14,60,15,200));
        assertEquals(166,HazardMarker.calloutY(60,191,60,190,200));
        assertEquals(74,HazardMarker.calloutY(180,48,180,50,200));
    }
}
