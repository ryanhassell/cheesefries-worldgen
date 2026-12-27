package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.TornadoLiftPolicy;
import org.realisticworldgen.planet.atmosphere.RankineProfile;
import org.realisticworldgen.planet.atmosphere.VortexRec;
import static org.junit.jupiter.api.Assertions.*;

class PlayerVortexContactTests {
    private final VortexEntityEffects.Funnel storm =
            new VortexEntityEffects.Funnel(1, VortexRec.KIND_TORNADO, 0, 0, 73, 92.5, 1, 0, 0);

    @Test void movingUnderCoverEndsAnOrbitEvenIfTheWindCouldStillLift() {
        double r = storm.rc();
        assertTrue(TornadoLiftPolicy.localWind(r, 0, storm.vPeak(), r, 1) >= TornadoLiftPolicy.PLAYER_WIND);
        assertTrue(storm.reachesPlayer(r, 95.62, 94));
        assertTrue(storm.reachesPlayer(r, 95, 95));
        assertFalse(storm.reachesPlayer(r, 95.62, 98));
        assertFalse(storm.reachesPlayer(1.51 * r, 95.62, 98));
    }

    @Test void ordinaryExitThrowsButRemoteRelocationDoesNot() {
        double r = storm.rc();
        double edge = 1.51 * r;
        assertEquals(TornadoLiftPolicy.Release.LEFT_RADIUS, TornadoLiftPolicy.release(
                TornadoLiftPolicy.LiftClass.MEDIUM, true, 2, 2, edge, r,
                TornadoLiftPolicy.localWind(edge, 0, storm.vPeak(), r, 1)));
        assertTrue(storm.reachesPlayer(edge, 95.62, 94));
        double end = RankineProfile.TAPER_END_RC * r;
        assertTrue(storm.reachesPlayer(Math.nextDown(end), 95.62, 94));
        assertFalse(storm.reachesPlayer(end, 95.62, 94));
        assertFalse(storm.reachesPlayer(4096, 95.62, 94));
    }
}
