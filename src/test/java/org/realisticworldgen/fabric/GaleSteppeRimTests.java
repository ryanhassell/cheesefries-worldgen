package org.realisticworldgen.fabric;

import java.util.HashSet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GaleSteppeRimTests {
    @Test void theSameRimInsideAChunkAndAcrossItsEdge() {
        for(int edge:new int[]{-3,0,2}) {
            var rim=new GaleSteppeBlocks.Rim(-16,0,(x,z)->x<edge);
            for(int x=-10;x<Math.min(0,edge);x++) for(int amount=1;amount<=6;amount++) {
                assertTrue(rim.inside(x+16,8));
                assertEquals(Math.min(amount,edge-x),rim.limit(x+16,8,amount));
            }
        }
    }

    @Test void noSeamOnOpenGroundAndEachColumnSampledOnlyOnce() {
        var reads=new HashSet<Integer>();
        var rim=new GaleSteppeBlocks.Rim(0,0,(x,z)-> {
            assertTrue(x>=-5&&x<=20&&z>=-5&&z<=20);
            assertTrue(reads.add(32*z+x));
            return true;
        });
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            assertTrue(rim.inside(x,z));
            assertEquals(6,rim.limit(x,z,6));
        }
        assertEquals(256+4*16*5+4*10,reads.size());
    }

    @Test void aSingleExcludedCornerSoftensBothAxesWithoutFlatteningTheCore() {
        var rim=new GaleSteppeBlocks.Rim(0,0,(x,z)->x!=7||z!=7);
        assertFalse(rim.inside(7,7));
        assertEquals(1,rim.limit(7,8,6));
        assertEquals(2,rim.limit(8,8,6));
        assertEquals(6,rim.limit(10,10,6));
    }

    @Test void oneQuartAboveAndBelowTheModelIsCheckedOnlyForTheShape() {
        GaleSteppeBlocks.Claim legacy=(x,z)->true;
        assertFalse(legacy.tapered());
        for(int offset=-5;offset<=5;offset++) {
            int excluded=100+offset;
            assertEquals(Math.abs(offset)>4,GaleSteppeBlocks.inBand(100,y->y!=excluded));
        }
    }

    @Test void aFlattenedSurfaceCannotSplitTheMaskAtAChunkBoundary() {
        // An excluded quart at x=1,z=8 is visible only at the built Y=100.
        // Either chunk may have model heights above or below the built surface.
        for(int offset=-4;offset<=4;offset++) {
            int model=100+offset;
            GaleSteppeBlocks.Claim shape=(x,z)->GaleSteppeBlocks.inBand(x<0?100:model,
                    y->x!=1||z!=8||y!=100);
            var left=new GaleSteppeBlocks.Rim(-16,0,shape);
            var right=new GaleSteppeBlocks.Rim(0,0,shape);
            assertEquals(2,left.limit(15,8,6));
            assertEquals(1,right.limit(0,8,6));
            // Even a locally owned column may touch the uncertain mask.
            assertEquals(1,right.limit(1,8,6));
            assertEquals(6,left.limit(10,8,6));
        }
    }
}
