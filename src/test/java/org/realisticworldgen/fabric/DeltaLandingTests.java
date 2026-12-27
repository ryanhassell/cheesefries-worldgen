package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DeltaLandingTests {
    @Test void sharedMouthUsesTheClosestBlockOnTheDeltaSide() {
        // Medium 847, reach 118352 at 14/16. Z -3137 belongs to cascade 117840.
        double[] at={-22577.0498046875,-3136.0046035768464};
        var hit=PlanetSites.deltaLanding(at,(x,z)->z>=-3136);
        assertArrayEquals(new double[]{-22577.5,-3135.5},hit);
        assertEquals(-22578,(int)Math.floor(hit[0]));
        assertEquals(-3136,(int)Math.floor(hit[1]));
    }

    @Test void validCentreStaysAndAnOccludedStationCannotClaimAnotherReach() {
        double[] at={-2.0,-1.0};
        assertSame(at,PlanetSites.deltaLanding(at,(x,z)->x==-2&&z==-1));
        int[] calls={0};
        assertNull(PlanetSites.deltaLanding(at,(x,z)->{calls[0]++;return z>=1;}));
        assertEquals(9,calls[0]);
        var corner=PlanetSites.deltaLanding(at,(x,z)->x==-1&&z==0);
        assertTrue(Math.hypot(corner[0]-at[0],corner[1]-at[1])<=PlanetSites.DELTA_LANDING_SLACK);
    }
}
