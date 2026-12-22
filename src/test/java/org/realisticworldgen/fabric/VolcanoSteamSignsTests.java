package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.VolcanoClock.State;
import org.realisticworldgen.planet.VolcanoWarnings;

import static org.junit.jupiter.api.Assertions.*;

class VolcanoSteamSignsTests {
    private static final VolcanoUnrest.Read REST = new VolcanoUnrest.Read(State.RESTLESS, 2000, 26000, false);

    private int count(int age, double pressure) {
        long t = REST.start() + age;
        return VolcanoUnrest.signs(REST, 7242, 480, 32, t - 20, t,
                new VolcanoUnrest.Pressure(k -> pressure, 1)).steaming();
    }

    @Test void equalOnsetsStillNeedTwoSeparatePressureSteps() {
        var vents = VolcanoWarnings.cracks(7242, REST.start(), REST.end() - REST.start(), 480, 32);
        assertEquals(5, vents.size());
        assertEquals(4687, vents.get(2).appearsAfter());
        assertEquals(4687, vents.get(4).appearsAfter());
        assertEquals(0, count(4686, 1));
        assertEquals(0, count(4687, Math.nextDown(1. / 6)));
        assertEquals(1, count(4687, 1. / 6));
        assertEquals(2, count(4687, 2. / 6));
        assertEquals(2, count(4687, 1));
        assertEquals(5, count(23999, 1));
    }

    @Test void visibilityCannotPromoteALaterCrackOrBreakATie() {
        var vents = VolcanoWarnings.cracks(7242, REST.start(), REST.end() - REST.start(), 480, 32);
        int[] ranks = {2, 4, 0, 3, 1};
        for(int i = 0; i < ranks.length; i++) assertEquals(ranks[i], VolcanoUnrest.openingRank(vents, i));
        int first = count(4691, 1. / 6);
        assertTrue(VolcanoUnrest.openingRank(vents, 2) < first);
        assertFalse(VolcanoUnrest.openingRank(vents, 4) < first);
    }

    @Test void manualShowUsesElapsedTimeAndCoolingClosesAllChannels() {
        long now = REST.start() + 4687;
        assertEquals(0, count(4687, 0));
        assertEquals(2, VolcanoUnrest.signs(REST, 7242, 480, 32, now - 20, now).steaming());
        var cooling = new VolcanoUnrest.Read(State.COOLING, 2000, 26000, false);
        assertSame(VolcanoUnrest.Signs.NONE, VolcanoUnrest.signs(cooling, 7242, 480, 32, now - 20, now,
                new VolcanoUnrest.Pressure(t -> { throw new AssertionError("cooling"); }, 1)));
    }
}
