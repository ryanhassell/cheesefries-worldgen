package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RiverLeafTests {
    @Test void flightStartsAtItsOwnAngleAndMovesOncePerTick() {
        var drift = new LeafDrift.State();
        var flight = new WeatherVisuals.Flight() {
            int ticks;
            public void step() { ticks++; }
            public float roll() { return -.5F + ticks * .125F; }
            public double vx() { return ticks * .1; }
            public double vy() { return -.03; }
            public double vz() { return -.01; }
        };
        assertEquals(-.5F, RiverLeafParticle.advanceFlight(flight, drift));
        assertEquals(-.375F, flight.roll());
        assertEquals(.1, drift.vx);
        assertEquals(-.03, drift.vy);
        assertEquals(-.01, drift.vz);
        assertEquals(-.375F, RiverLeafParticle.advanceFlight(flight, drift));
        assertEquals(2, flight.ticks);
    }

    @Test void upstreamSeedingRespondsToPhysicalWindAndKeepsSeasonAndRateLimits() {
        for (double wind : new double[]{0, .075, .2, Double.NaN})
            assertEquals(0, RiverLeafDrift.galeSeed(true, wind, 0));
        assertEquals(0, RiverLeafDrift.galeSeed(false, .85, 0));
        assertEquals(.25, RiverLeafDrift.galeSeed(true, 10.5 / 20, 0), 1e-9);
        assertEquals(.8, RiverLeafDrift.galeSeed(true, 17.0 / 20, 1), 1e-9);
        assertEquals(1, RiverLeafDrift.galeSeed(true, 45.0 / 20, 0));
        assertEquals(0, RiverLeafDrift.autumnSeed(false, 1, .2, 0));
        assertEquals(.5, LeafDrift.seedWant(0, 1, 1));
        assertEquals(0, LeafDrift.seedWant(0, 1, 0));
    }

    @Test void narrowWaterImmediatelyBelowTheCrownIsCheckedFirst() {
        int[] probes = {0};
        assertTrue(AutumnLeaves.nearWater(-17, 70, 31, 0, 0, (x, z, lo, hi) -> {
            probes[0]++;
            assertEquals(64, lo);
            assertEquals(70, hi);
            return x == -17 && z == 31;
        }));
        assertEquals(1, probes[0]);
    }

    @Test void distantBankRaysRemainBoundedAndRejectDeepWater() {
        assertTrue(AutumnLeaves.nearWater(0, 70, 0, 1, 0, (x, z, lo, hi) -> x == 0 && z == -11));
        int[] probes = {0};
        assertFalse(AutumnLeaves.nearWater(0, 70, 0, 1, 0, (x, z, lo, hi) -> {
            probes[0]++;
            return lo <= 63 && 63 <= hi;
        }));
        assertEquals(17, probes[0]);
    }
}
