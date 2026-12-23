package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtlasService.Visit;
import static org.junit.jupiter.api.Assertions.*;

class AtlasVisitTests {
    private static final String OVERWORLD="minecraft:overworld";

    @Test void eachQuadrantChoosesTheNearest27ChunksIncludingTheOldNine() {
        for(int x:new int[]{4,12}) for(int z:new int[]{4,12}) {
            long mask=Visit.footprint(x,z);
            assertEquals(27,Long.bitCount(mask));
            assertEquals(mask,Visit.footprint(x-16,z-16));
            assertEquals(mask,Visit.footprint(x-4,z+3));
            int furthest=0,nearestExcluded=Integer.MAX_VALUE;
            for(int dz=-3;dz<=3;dz++) for(int dx=-3;dx<=3;dx++) {
                int bx=dx*16+8-x,bz=dz*16+8-z,distance=bx*bx+bz*bz;
                if((mask&Visit.bit(dx,dz))!=0) furthest=Math.max(furthest,distance);
                else {
                    assertTrue(Math.abs(dx)>1||Math.abs(dz)>1);
                    nearestExcluded=Math.min(nearestExcluded,distance);
                }
            }
            assertTrue(furthest<=nearestExcluded);
        }
    }

    @Test void retryOnlyLoadingChunksUntilMovingOrChangingSurveyConditions() {
        long area=Visit.footprint(-1,-1);
        long missing=Visit.bit(0,3)|Visit.bit(1,-1),hidden=Visit.bit(0,0);
        assertEquals(missing,area&missing);
        var partial=new Visit(OVERWORLD,-1,-1,false,area,area&~(missing|hidden),missing,120);
        assertEquals(0,partial.wanted(area,119));
        assertEquals(missing,partial.wanted(area,120));
        var complete=new Visit(OVERWORLD,-1,-1,false,area,area,0,140);
        assertEquals(0,complete.wanted(area,350));
        long next=Visit.footprint(0,-1);
        var moved=Visit.at(partial,OVERWORLD,0,-1,false,false);
        assertNotEquals(0,moved.wanted(next,121)&Visit.bit(-1,0));
        assertNotEquals(0,moved.wanted(next,121)&Visit.bit(0,-1));
        assertEquals(area,Visit.at(complete,"example:other",-1,-1,false,false).wanted(area,102));
        assertEquals(area,Visit.at(complete,OVERWORLD,-1,-1,true,false).wanted(area,102));
        assertEquals(area,Visit.at(complete,OVERWORLD,-1,-1,false,true).wanted(area,102));
        assertEquals(area,Visit.at(null,OVERWORLD,-1,-1,false,false).wanted(area,102));
    }

    @Test void movementAcrossChunkAndHalfChunkBoundariesOnlyRequestsNewGround() {
        long area=Visit.footprint(-1,-1);
        var previous=new Visit(OVERWORLD,-1,-1,false,area,area,0,120);
        for(int x=-65;x<=64;x+=4) for(int z=-65;z<=64;z+=4) {
            long next=Visit.footprint(x,z);
            long wanted=Visit.at(previous,OVERWORLD,x>>4,z>>4,false,false).wanted(next,115);
            assertEquals(0,wanted&~next);
            for(int dz=-3;dz<=3;dz++) for(int dx=-3;dx<=3;dx++) {
                long bit=Visit.bit(dx,dz);
                if((next&bit)==0) continue;
                int oldX=(x>>4)+dx+1,oldZ=(z>>4)+dz+1;
                boolean visited=Math.abs(oldX)<=3&&Math.abs(oldZ)<=3&&(area&Visit.bit(oldX,oldZ))!=0;
                assertEquals(!visited,(wanted&bit)!=0);
            }
        }
    }

    @Test void allAbsentChunksRetryEvenAcrossTickCounterWrap() {
        int now=Integer.MAX_VALUE-10;
        long area=Visit.footprint(0,0);
        var visit=new Visit(OVERWORLD,127,0,false,area,0,area,now+Visit.RETRY_TICKS);
        assertEquals(0,visit.wanted(area,now+19));
        assertEquals(area,visit.wanted(area,now+20));
    }
}
