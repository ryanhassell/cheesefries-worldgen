package org.realisticworldgen.fabric;

import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biomes;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Ecoregions;
import org.realisticworldgen.planet.TreeHollows;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.TreeHollowDecoration.*;
import static org.realisticworldgen.planet.Ecoregions.Zone.*;

class OldGrowthSnagTests {
    private static Ecoregions.Region stand(Ecoregions.Zone zone,double age) {
        return new Ecoregions.Region(zone,zone.band,age,0,0,0,0,0);
    }

    @Test void onlyTheOldestMatchingWoodsGainSnags() {
        var old=stand(COOL_OLD_GROWTH,.90);
        assertEquals(Snag.ORDINARY,snagRoll(true,old,1,.029));
        assertEquals(Snag.NONE,snagRoll(false,old,1,.05));
        assertEquals(Snag.NONE,snagRoll(true,stand(COOL_OLD_GROWTH,.60),1,.03));
        assertEquals(Snag.OLD_GROWTH,snagRoll(true,stand(COOL_OLD_GROWTH,.75),1,.0649));
        assertEquals(Snag.NONE,snagRoll(true,stand(COOL_OLD_GROWTH,.75),1,.0651));
        assertEquals(Snag.OLD_GROWTH,snagRoll(true,old,1,.0999));
        assertEquals(Snag.NONE,snagRoll(true,stand(COOL_OLD_GROWTH,1),1,.1));
        assertEquals(Snag.NONE,snagRoll(true,old,.4,.05));
        assertEquals(Snag.OLD_GROWTH,snagRoll(true,stand(BOREAL_OLD_GROWTH,.90),.45,.04));
        for(var zone:Ecoregions.Zone.values()) if(zone!=COOL_OLD_GROWTH&&zone!=BOREAL_OLD_GROWTH)
            assertEquals(Snag.NONE,snagRoll(true,stand(zone,.95),1,.04));
        assertTrue(coreBiome(COOL_OLD_GROWTH,Biomes.DARK_FOREST));
        assertTrue(coreBiome(COOL_OLD_GROWTH,Biomes.OLD_GROWTH_BIRCH_FOREST));
        assertTrue(coreBiome(BOREAL_OLD_GROWTH,Biomes.OLD_GROWTH_SPRUCE_TAIGA));
        assertTrue(coreBiome(BOREAL_OLD_GROWTH,Biomes.OLD_GROWTH_PINE_TAIGA));
        assertFalse(coreBiome(COOL_OLD_GROWTH,Biomes.FOREST));
        assertFalse(coreBiome(BOREAL_OLD_GROWTH,Biomes.DARK_FOREST));
        assertFalse(coreBiome(BOREAL_OLD_GROWTH,null));
    }

    @Test void controlledChunkRolls() {
        for(double age:new double[]{.40,.60,.66,.75,.90}) {
            var wood=stand(COOL_OLD_GROWTH,age);
            double rate=TreeHollows.rate(wood,.7);
            int before=0,after=0;
            for(int i=0;i<16384;i++) {
                int x=((i&127)-64)*16,z=((i>>7)-64)*16;
                long seed=847L^x*0x9E3779B97F4A7C15L^z*0xC2B2AE3D27D4EB4FL^0x7A11E5L;
                var random=RandomSource.create(seed);
                random.nextDouble(); // hollow roll
                double draw=random.nextDouble();
                boolean base=draw<rate*TreeHollows.SNAGS_PER_CHUNK;
                var roll=snagRoll(true,wood,rate,draw);
                assertEquals(base,roll==Snag.ORDINARY);
                assertEquals(base,snagRoll(false,wood,rate,draw)!=Snag.NONE);
                if(base)before++;
                if(roll!=Snag.NONE)after++;
            }
            System.out.println("SNAGS age="+age+" n=16384 before="+before+" after="+after);
            if(age<=.60)assertEquals(before,after);
            else assertTrue(after>before);
        }
    }
}
