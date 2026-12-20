package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.AtmosphereSkyMapping.Input;
import org.realisticworldgen.client.AtmosphereSkyMapping.Smoother;
import static org.junit.jupiter.api.Assertions.*;

class SkyRangeTests {
    @Test void changingRangeCannotCreateFogOnAClearDay() {
        var sky = new Smoother();
        for (double range : new double[]{64, 512, 32, 256, 24, 512, 96, 1024}) {
            sky.step(Input.clear(range));
            assertEquals(range, sky.renderEnd());
            assertEquals(range, sky.fogEnd());
            assertEquals(0, sky.cloudShare());
        }
    }

    @Test void partialDeckKeepsItsWeightDuringRangeChange() {
        var sky = new Smoother();
        for (int i = 0; i < 60; i++) sky.step(deck(128, .42));
        for (double cap : new double[]{512, 32, 256, 24, 320, 64}) {
            sky.step(deck(cap, .42));
            assertEquals(.42, sky.cloudShare(), 1e-10);
            assertEquals(AtmosphereSkyMapping.deckEnd(.42, cap), sky.fogEnd(), 1e-8);
        }
    }

    @Test void enteringAndLeavingACloudIsStillRateLimited() {
        var sky = new Smoother();
        for (int tick = 0; tick < 100; ++tick) {
            double previous = sky.cloudShare();
            sky.step(deck(tick % 2 == 0 ? 512 : 64, tick < 50 ? 1 : 0));
            assertEquals(tick < 50 ? .02 : -.02, sky.cloudShare() - previous, 1e-10);
        }
        assertEquals(0, sky.cloudShare(), 1e-10);
    }

    @Test void resetAndVeryShortRangeDoNotLeaveInvalidEnds() {
        var sky = new Smoother();
        sky.step(deck(32, 1));
        sky.reset();
        for (double cap : new double[]{0, 24, 64, 1024}) {
            sky.step(Input.clear(cap));
            assertEquals(Math.max(cap, 24), sky.fogEnd());
            assertEquals(0, sky.cloudShare());
        }
    }

    private static Input deck(double cap, double weight) {
        return new Input(true, 0, 0, false, Double.POSITIVE_INFINITY, weight, 0, Double.NaN, 64, cap);
    }
}
