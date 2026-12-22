package org.realisticworldgen.fabric;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Glaciers;
import static org.junit.jupiter.api.Assertions.*;

class GlacierLandingTests {
    private static final double[] EAST={1,0};
    private static final PlanetSites.Voxel YES=(x,y,z)->true;
    private static Glaciers.At ice(double thickness,double gap) {
        return new Glaciers.At(null,Glaciers.Part.ICE,119.75,119.75-thickness,0,0,0,thickness,gap,
                false,false,0,false,Double.NaN,null);
    }

    @Test void retriesUntilBothTheQuartAndTheStandingBlockQualify() {
        // First three offsets are +14, +10, +6. The first quart misses the ice,
        // then another biome wins. Y=119 is ice, so check the quart containing Y=120.
        var result=PlanetSites.glacierLanding(-120.4,-76.4,EAST,"valley",Long.MAX_VALUE,
                (x,z)->ice(6,0),(x,y,z)->x==-122&&y==122&&z!=-62,
                (x,y,z)->x==-121&&y==120&&z!=-67);
        assertEquals(List.of(new PlanetSites.Site(-121,120,-71,"valley")),result);
    }

    @Test void centreMustPassTheSameChecksAsItsNeighbours() {
        for(double gap:new double[]{0,7}) {
            var result=PlanetSites.glacierLanding(0,0,EAST,"valley",Long.MAX_VALUE,
                    (x,z)->z==0?ice(12,gap):ice(5,0),YES,YES);
            assertEquals(gap==0?List.of(new PlanetSites.Site(0,120,0,"valley")):List.of(),result);
        }
    }

    @Test void noUncheckedFallbackOrWorkAfterTimeout() {
        int[] reads={0};
        PlanetSites.GlacierColumn columns=(x,z)->{reads[0]++;return ice(12,0);};
        assertTrue(PlanetSites.glacierLanding(0,0,EAST,"",Long.MAX_VALUE,columns,YES,(x,y,z)->false).isEmpty());
        assertEquals(89,reads[0]);
        assertTrue(PlanetSites.glacierLanding(0,0,EAST,"",Long.MIN_VALUE,columns,YES,YES).isEmpty());
        assertEquals(89,reads[0]);
    }
}
