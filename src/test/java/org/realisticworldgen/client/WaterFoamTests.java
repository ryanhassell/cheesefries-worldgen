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

    @Test void missingAddonAndZeroBandsNeverReadTheNeighbour() {
        var disabled = new WeatherVisuals() {};
        for (int requested : new int[]{disabled.foamBand(255, -7, 9), 0, -1}) {
            assertEquals(0, RiverWaterLook.surfaceBand(requested, () -> fail("read above an unaccented cell")));
        }
    }

    @Test void positiveBandsCheckWaterOnceAndStayWithinTheRendererArray() {
        int[] reads = {0};
        for (int requested : new int[]{1, 2, 3, 255}) {
            assertEquals(Math.min(3, requested), RiverWaterLook.surfaceBand(requested, () -> {
                reads[0]++;
                return false;
            }));
            assertEquals(0, RiverWaterLook.surfaceBand(requested, () -> {
                reads[0]++;
                return true;
            }));
        }
        assertEquals(8, reads[0]);
    }
}
