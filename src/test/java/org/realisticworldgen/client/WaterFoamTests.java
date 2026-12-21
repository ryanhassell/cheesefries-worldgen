package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.AirPuffParticle.Appearance;

import static org.junit.jupiter.api.Assertions.*;

class WaterFoamTests {
    @Test void surfUsesPhysicalWindForLiveWeatherAndLeavesFallbackInMetresPerSecond() {
        assertEquals(new SurfWindAuthority.Wind(3, -4), SurfWindAuthority.select(3, -4, null));
        assertEquals(new SurfWindAuthority.Wind(0, 0),
                SurfWindAuthority.select(3, -4, new LocalWeatherView.Wind(0, 0)));
        var breeze = SurfWindAuthority.select(3, -4, new LocalWeatherView.Wind(.075, 0));
        assertEquals(1.5, breeze.x(), 1e-9);
        assertEquals(0, breeze.z());
        var gale = SurfWindAuthority.select(3, -4, new LocalWeatherView.Wind(-1.2, 1.6));
        assertEquals(-14.4, gale.x(), 1e-9);
        assertEquals(19.2, gale.z(), 1e-9);
        assertEquals(24, Math.hypot(gale.x(), gale.z()), 1e-9);
    }

    private static float sizeAfter(Appearance puff, int ticks) {
        float size = puff.size();
        for (int i = 0; i < ticks; i++) size *= puff.grow();
        return size;
    }

    @Test void cliffSprayDoesNotUseTheUnboundedBreathCurve() {
        double dy = 12.5 / Shoreline.RISE;
        // Before the split this breath calculation also ran for spray.
        Appearance breath = Appearance.of(false, 0, dy, 0, 8, .5F, .5F);
        assertEquals(114, breath.lifetime());
        assertEquals(.62F, breath.full());
        assertEquals(24.56, sizeAfter(breath, 85), .01);

        Appearance foam = Appearance.of(true, 0, dy, 0, 8, .5F, .5F);
        assertEquals(29, foam.lifetime());
        assertTrue(sizeAfter(foam, foam.lifetime()) < .34F);
    }

    @Test void evenTheLargestFoamRollStaysSmallThroughItsLastTick() {
        double dy = AirSurge.climb(5, 1, 20, Shoreline.TALLEST) / Shoreline.RISE;
        for (double speed : new double[]{0, .04, .06, 1, dy, 10}) {
            Appearance foam = Appearance.of(true, speed, speed, -speed, 15, 1, 1);
            assertTrue(foam.lifetime() <= 36);
            assertTrue(sizeAfter(foam, foam.lifetime()) < .8F);
        }
        assertEquals(Appearance.of(false, .01, .02, .03, 4, .2F, .9F),
                Appearance.of(true, .01, .02, .03, 4, .2F, .9F));
    }

    private static org.realisticworldgen.fabric.RiverCurrentPackets.Column column(int height, int rapid) {
        return new org.realisticworldgen.fabric.RiverCurrentPackets.Column(0,60,height,
                (short)1,(short)0,(short)50,(byte)rapid);
    }

    @Test void changingRapidIntensityAloneDoesNotRebuildWater() {
        var calm=column(62,0);
        for(int rapid=0;rapid<256;rapid++) {
            assertFalse(RiverWaterLook.needsRemesh(calm,column(62,rapid),-7,9));
        }
    }

    @Test void aRealWaterLevelChangeStillRebuildsTheColumn() {
        assertTrue(RiverWaterLook.needsRemesh(column(62,0),column(63,255),-7,9));
    }
}
