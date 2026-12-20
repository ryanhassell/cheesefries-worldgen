package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.atmosphere.FlashEvent;

import static org.junit.jupiter.api.Assertions.*;

class StormFunnelFlashTests {
    @Test void sleepOffsetAndFractionalWeatherTimeApplyToBothSelectionAndDecay() {
        var window = new StormFunnelRenderer.FlashWindow();
        long gameTick = 5001;
        double weatherTick = 17000.5;
        var flash = new FlashEvent(16999, 100, 200, 300, false, false, 7);
        StormFunnelRenderer.FlashWindow.Source sky = (from, to, out) -> {
            if (from <= flash.tick() && flash.tick() < to) out.add(flash);
        };
        window.sample(gameTick, sky);
        assertEquals(0, window.lift(100, 300)); // the old query misses the event entirely
        window.sample(weatherTick, sky);
        assertEquals(.9 * Math.exp(-1), window.lift(100, 300), 1e-10);
        assertEquals(.45 * Math.exp(-1), window.lift(4100, 300), 1e-10);
        assertEquals(0, window.lift(8100, 300));
    }

    @Test void lookupUsesFiveWeatherTicksWithoutReplayingThePreviousWindow() {
        var window = new StormFunnelRenderer.FlashWindow();
        window.sample(120.75, (from, to, out) -> {
            assertEquals(116, from);
            assertEquals(121, to);
            out.add(new FlashEvent(120, 0, 200, 0, true, false, 1));
        });
        assertEquals(.9 * Math.exp(-.5), window.lift(0, 0), 1e-10);
        window.sample(2, (from, to, out) -> {
            assertEquals(0, from);
            assertEquals(3, to);
            assertTrue(out.isEmpty());
        });
        assertEquals(0, window.lift(0, 0));
        window.sample(Double.NaN, (from, to, out) -> fail("invalid weather time"));
        assertEquals(0, window.lift(0, 0));
    }
}
