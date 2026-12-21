package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtlasService.Visit;
import static org.junit.jupiter.api.Assertions.*;

class AtlasVisitTests {
    private static final String OVERWORLD="minecraft:overworld";

    @Test void nineDistinctChunksAndOnlyMissingNeighboursRetriedAfterOneSecond() {
        int mask=0;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            int bit=Visit.bit(dx,dz);
            assertEquals(1,Integer.bitCount(bit));
            assertEquals(0,mask&bit);
            mask|=bit;
        }
        assertEquals(Visit.ALL,mask);
        int missing=Visit.bit(1,0)|Visit.bit(1,-1);
        var partial=new Visit(OVERWORLD,-1,-4,false,missing,120);
        assertEquals(0,Visit.wanted(partial,OVERWORLD,-1,-4,false,119,false));
        assertEquals(missing,Visit.wanted(partial,OVERWORLD,-1,-4,false,120,false));
        var complete=new Visit(OVERWORLD,-1,-4,false,0,140);
        assertEquals(0,Visit.wanted(complete,OVERWORLD,-1,-4,false,350,false));
    }

    @Test void crossingAChunkOrLevelAndForcedObservationsDoNotReuseOldMasks() {
        var visit=new Visit(OVERWORLD,-1,0,false,Visit.bit(-1,1),120);
        assertEquals(Visit.ALL,Visit.wanted(visit,OVERWORLD,0,0,false,102,false));
        assertEquals(Visit.ALL,Visit.wanted(visit,OVERWORLD,-1,-1,false,102,false));
        assertEquals(Visit.ALL,Visit.wanted(visit,"example:other",-1,0,false,102,false));
        assertEquals(Visit.ALL,Visit.wanted(visit,OVERWORLD,-1,0,true,102,false));
        assertEquals(Visit.ALL,Visit.wanted(visit,OVERWORLD,-1,0,false,102,true));
        assertEquals(Visit.ALL,Visit.wanted(null,OVERWORLD,-1,0,false,102,false));
    }

    @Test void allAbsentChunksRetryEvenAcrossTickCounterWrap() {
        int now=Integer.MAX_VALUE-10;
        var visit=new Visit(OVERWORLD,127,0,false,Visit.ALL,now+Visit.RETRY_TICKS);
        assertEquals(0,Visit.wanted(visit,OVERWORLD,127,0,false,now+19,false));
        assertEquals(Visit.ALL,Visit.wanted(visit,OVERWORLD,127,0,false,now+20,false));
    }
}
