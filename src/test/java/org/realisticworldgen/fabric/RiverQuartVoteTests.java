package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RiverQuartVoteTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void allMasksKeepTheFirstWetReachAndStopOnceDecided() {
        // Bit zero is the centre. Bits 1..4 are NW, NE, SW and SE in reach order.
        for(int bits=0;bits<32;bits++) {
            int mask=bits;
            int[] probes={0};
            int first=PlanetBiomeSource.riverVote(i->{
                assertEquals(probes[0]++,i,"changed reach order");
                return (mask&(1<<i))!=0;
            });
            boolean river=(mask&1)!=0||Integer.bitCount(mask&30)>=2;
            assertEquals(river?Integer.numberOfTrailingZeros(mask):-1,first,"mask "+mask);
            // A skipped suffix must be irrelevant even if all its columns were wet.
            // One fewer probe must leave the outcome undecided.
            assertTrue(decided(mask,probes[0]),"stopped early for mask "+mask);
            assertFalse(decided(mask,probes[0]-1),"redundant read for mask "+mask);
        }
    }

    private static boolean decided(int mask,int reads) {
        if(reads==0) return false;
        if((mask&1)!=0) return true;
        int corners=Integer.bitCount(mask&((1<<reads)-1));
        return corners>=2||corners+5-reads<2;
    }
}
