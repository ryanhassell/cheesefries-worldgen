package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Sediment;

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

    @Test void highNorthWestBankCannotHideTheWetCentre() {
        // Small 847, X -5834 Z -130. The northwest bank at 147.21
        // excludes the water at 136 from the normal eight-block vote.
        var pool=column(129,136,136,.616,Double.NEGATIVE_INFINITY);
        assertTrue(PlanetBiomeSource.steepBankWater(136,147.21,pool,63));
        assertTrue(PlanetBiomeSource.steepBankWater(128,147.21,pool,63));
        assertFalse(PlanetBiomeSource.steepBankWater(124,147.21,pool,63));
        assertFalse(PlanetBiomeSource.steepBankWater(140,151,pool,63));
        assertFalse(PlanetBiomeSource.steepBankWater(136,144,pool,63));
        assertFalse(PlanetBiomeSource.steepBankWater(136,147,column(129,136,136,1,Double.NEGATIVE_INFINITY),63));
        assertFalse(PlanetBiomeSource.steepBankWater(132,147,column(129,136,131,.5,Double.NEGATIVE_INFINITY),63));
        assertFalse(PlanetBiomeSource.steepBankWater(132,147,column(129,136,136,.5,136),63));
        assertFalse(PlanetBiomeSource.steepBankWater(60,85,column(61,63,63,.5,Double.NEGATIVE_INFINITY),63));
    }

    private static PlanetModel.Sample column(double bed,double water,double river,double ratio,double fall) {
        return new PlanetModel.Sample(bed,water,.4,.39,0,0,0,0,0,0,Sediment.GRAVEL,0,0,ratio,river,fall,0,0,0,0,0,0);
    }

    private static boolean decided(int mask,int reads) {
        if(reads==0) return false;
        if((mask&1)!=0) return true;
        int corners=Integer.bitCount(mask&((1<<reads)-1));
        return corners>=2||corners+5-reads<2;
    }
}
