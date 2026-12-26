package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SurfVoiceTests {
    @Test void newLevelCannotReuseThePreviousBreakEvenMidSurvey() {
        var coast = new String("overworld");
        var inland = new String("overworld");
        for (int age = 1; age <= WaterVoices.SURF_GATE; age++) {
            var voices = new WaterVoices();
            assertTrue(voices.surfDue(coast));
            for (int j = 1; j < age; j++) assertFalse(voices.surfDue(coast));
            assertTrue(voices.surfDue(inland), "missed transfer at age " + age);
            assertTrue(voices.surfDue(coast), "missed immediate return");
        }
    }

    @Test void rewindingTheClockInPlaceDoesNotRestartTheSurfSurvey() {
        var air = new Air.State();
        var coast = new Object();
        var voices = new WaterVoices();
        air.time = 12000;
        air.beginLevel(null, coast);
        assertTrue(voices.surfDue(coast));
        long epoch = air.levelEpoch;
        air.time = 5;
        air.beginLevel(coast, coast);
        assertNotEquals(epoch, air.levelEpoch);
        for (int i = 1; i < WaterVoices.SURF_GATE; i++) assertFalse(voices.surfDue(coast));
        assertTrue(voices.surfDue(coast));
    }
}
