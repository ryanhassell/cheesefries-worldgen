package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.CaveCeilingDrips;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class CaveDripDiscoveryTests {
    @Test void checkLiveAdjacentSectionsAgainAfterAnEmptyPass() {
        var occupied=new HashSet<Integer>();
        occupied.add(5); // A low mountain cannot support any impact within reach of this observer.
        assertFalse(CaveDripPackets.possible(455,0,occupied::contains));
        assertFalse(CaveDripPackets.possible(455,1,occupied::contains));
        occupied.add(359>>4); // Longest fall from the low edge of reach. Empty sections between.
        assertTrue(CaveDripPackets.possible(455,1,occupied::contains));
        assertFalse(CaveDripPackets.possible(455,0,occupied::contains));
        occupied.add(408>>4); // A roof in a newly occupied section restores the dry seep.
        assertTrue(CaveDripPackets.possible(455,0,occupied::contains));
        occupied.clear();
        assertFalse(CaveDripPackets.possible(455,1,occupied::contains));
        occupied.add(31); // Roof at Y496, source Y495, impact Y447 in a different section.
        assertFalse(CaveDripPackets.possible(448,0,occupied::contains));
        occupied.add(27);
        assertTrue(CaveDripPackets.possible(448,0,occupied::contains));
    }

    @Test void everyReachableDropSurvivesAcrossNegativeAndPositiveSectionBoundaries() {
        for(int y=-16;y<16;y++)for(int dy=-CaveDripPackets.REACH;dy<CaveDripPackets.REACH;dy++)
            for(int drop=CaveCeilingDrips.MIN_DROP;drop<=CaveCeilingDrips.MAX_DROP;drop++) {
                int impact=(y+dy-drop)>>4,roof=(y+dy+1)>>4;
                assertTrue(CaveDripPackets.possible(y,0,sy->sy==impact||sy==roof));
                assertTrue(CaveDripPackets.possible(y,Float.MIN_VALUE,sy->sy==impact));
            }
    }
}
