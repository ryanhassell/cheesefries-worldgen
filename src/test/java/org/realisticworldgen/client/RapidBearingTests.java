package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.surf.RapidVoice;

import static org.junit.jupiter.api.Assertions.*;

class RapidBearingTests {
    private static final RapidVoice REACH = new RapidVoice(8, 0, 70, 0, .07, 4, .8);

    @Test void followBothApproachesWithoutChangingSurveyGainPitchOrLoop() {
        for (int sign : new int[]{-1, 1}) {
            var s = new Air.State();
            s.x = sign * 38;
            s.y = 70;
            var rapid = WaterVoices.survey(REACH, s);
            assertNotNull(rapid);
            assertEquals("water.rapid.distant", rapid.bid().sound());
            for (int i = 0; i < WaterVoices.RAPID_GATE; i++) {
                s.x = sign * (38 - .216 * i);
                var p = rapid.placed(s);
                assertEquals(s.x - sign * RapidVoice.PLACE, p.x(), 1e-9);
                assertEquals(70, p.y());
                assertEquals(0, p.z());
                assertEquals("rapid", p.key());
                assertEquals(rapid.bid().sound(), p.sound());
                assertEquals(REACH.volume(38), p.volume());
                assertEquals(REACH.pitch(38), p.pitch());
            }
            assertEquals("water.rapid.roar", WaterVoices.survey(REACH, s).bid().sound());
        }
    }

    @Test void physicalCrossingAndStationaryPlacementAreStable() {
        var s = new Air.State();
        s.y = 70;
        s.x = -9;
        var rapid = WaterVoices.survey(REACH, s);
        assertEquals(rapid.bid(), rapid.placed(s));
        for (double x : new double[]{-6, -1, 0, 1, 6, 7, 9}) {
            s.x = x;
            assertEquals(Math.max(0, x - 6), rapid.placed(s).x(), 1e-9);
        }
    }

    @Test void onlySurveyAdmitsQuietWaterAndWrapDropsAnOldReach() {
        var s = new Air.State();
        s.y = 70;
        assertNull(WaterVoices.survey(null, s));
        s.x = 78.5;
        var rapid = WaterVoices.survey(REACH, s);
        assertNotNull(rapid);
        s.x = 79;
        assertNull(WaterVoices.survey(REACH, s));
        assertTrue(rapid.inRange(s));
        assertEquals(rapid.bid().volume(), rapid.placed(s).volume());
        s.x -= 16_384;
        assertFalse(rapid.inRange(s));
    }
}
