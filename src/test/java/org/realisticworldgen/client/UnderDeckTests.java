package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.HazeModel;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.client.AtmosphereSkyMapping.*;

class UnderDeckTests {
    private static final Input DENSE = new Input(true, .8, .95, false, 3000, 0, 0, 0, 64, 320);

    @Test void weightRequiresLowDarkCoverOverhead() {
        assertEquals(0, underDeckWeight(16, .5, 1));
        assertEquals(0, underDeckWeight(16, 1, .25));
        assertEquals(.125, underDeckWeight(140, .7, .475), 1e-9);
        for (double gap : new double[]{-1, 260, 300, Double.NaN})
            assertEquals(0, underDeckWeight(gap, 1, 1));
        assertEquals(320, underDeckEnd(Double.NaN, 0, 320));
        assertEquals(44, underDeckEnd(16, 1, 320));
        assertEquals(77, underDeckEnd(18, 1, 320));
        assertEquals(110, underDeckEnd(20, 1, 320));
        assertEquals(80, underDeckEnd(20, 1, 80));
        assertEquals(215, underDeckEnd(140, .5, 320));
    }

    @Test void smoothApproachAndReleasePreserveTheThickestFogAndDensitySetting() {
        var s = new Smoother();
        for (int tick = 1; tick <= 60; tick++) {
            double previous = tick == 1 ? 320 : s.fogEnd();
            s.step(DENSE, 76, 1, 0x0066ff);
            assertTrue(previous - s.fogEnd() <= SLEW * 320);
            assertEquals(Math.min(1, tick * SLEW), s.underWeight(), 1e-9);
        }
        assertEquals(44, s.fogEnd());
        assertEquals(.35, s.tint(1, 0), 1e-6);
        assertEquals(.61, s.tint(1, 1), 1e-6);
        assertEquals(1, s.tint(1, 2));
        assertEquals(320, FogDensity.end(320, (float) s.fogEnd(), 0, 24));
        assertEquals(22, FogDensity.end(320, (float) s.fogEnd(), 2, 12));
        var inside = new Input(true, .8, .95, false, 500, 1, 0, 0, 85, 320);
        for (int i = 0; i < 60; i++) s.step(inside, 76, 1, 0);
        assertEquals(20, s.fogEnd());
        assertEquals(0, s.underWeight());
        for (int i = 0; i < 60; i++) s.step(DENSE);
        assertEquals(320, s.fogEnd());
        assertEquals(1, s.tint(1, 0));
    }

    @Test void hazeKeepsRainCurveUntilUnderTheBank() {
        for (double rain : new double[]{0, .5, 1}) {
            assertEquals(HazeModel.lengthBlocks(rain), HazeModel.lengthBlocks(rain, 0));
            assertEquals(160, HazeModel.lengthBlocks(rain, 1));
        }
    }
}
