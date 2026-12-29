package org.realisticworldgen.fabric;

import java.util.HashSet;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Noise;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.LowlandRiverRocks.*;

class LowlandRiverRocksTests {
    @Test void noSupplyOnSoftOrSlowReaches() {
        assertEquals(0,supply(.52,.2));
        assertEquals(0,supply(.95,.02));
        assertEquals(.25,supply(.73,.04),1e-9);
        assertEquals(1,supply(1,.7));
    }

    @Test void avoidBothTheAxisAndTheWanderingThread() {
        assertFalse(shoulder(.22,-.21));
        assertFalse(shoulder(.33,.14));
        assertFalse(shoulder(-.41,-.2));
        assertFalse(shoulder(.94,0));
        assertTrue(shoulder(-.61,.18));
    }

    @Test void theDrawIsBoundedAndOrderIndependent() {
        int hits=0;
        for(int i=-5000;i<5000;i++) {
            long mark=draw(847,i*16,-128);
            assertEquals(mark,draw(847,i*16,-128));
            if(Noise.unit(mark)<CHANCE*supply(.73,.04))hits++;
        }
        // At one quarter supply the draw is 7.68%, before actual site checks.
        assertTrue(hits>670&&hits<875);
    }

    @Test void noStripsRectanglesOrLooseCorners() {
        var shapes=new HashSet<Integer>();
        for(int i=0;i<1024;i++) {
            int mask=footprint(draw(i,-32,80));
            shapes.add(mask);
            assertTrue((mask&16)!=0);
            assertTrue(Integer.bitCount(mask)==5||Integer.bitCount(mask)==6);
            int connected=16;
            for(int j=0;j<2;j++)
                connected|=mask&((connected<<3)|(connected>>3)|((connected&0b011011011)<<1)|((connected&0b110110110)>>1));
            assertEquals(mask,connected);
            int rows=0,columns=0;
            for(int j=0;j<3;j++) {
                if((mask&(7<<(j*3)))!=0)rows++;
                if((mask&(0b001001001<<j))!=0)columns++;
            }
            assertTrue(rows*columns>Integer.bitCount(mask));
        }
        assertEquals(24,shapes.size());
    }
}
