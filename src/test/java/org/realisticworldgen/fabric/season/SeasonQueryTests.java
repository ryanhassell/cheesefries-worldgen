package org.realisticworldgen.fabric.season;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.season.SeasonCalendar;
import org.realisticworldgen.planet.season.SeasonHemisphere;
import org.realisticworldgen.planet.season.SeasonHemisphere.Request;
import org.realisticworldgen.planet.season.SeasonHemisphere.Target;
import org.realisticworldgen.planet.season.SeasonSetPlan;

import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class SeasonQueryTests {
    private static final Pattern DATE = Pattern.compile("day (\\d+) of 32, phase ([0-9.]+)");

    @Test void newWorldShowsNorthernSpringOnEveryTopology() {
        for (Topology topology : Topology.values()) {
            var snap = new Seasons.Snapshot(Seasons.newWorldStartTick(0, topology == Topology.CUBE), 0, SeasonCalendar.identity());
            var here = Target.of(topology, Request.HERE, topology == Topology.CUBE ? .5 : -.5);
            String reply = SeasonCommands.queryCalendar(topology, snap, here, 5, -15);
            assertTrue(reply.contains("day 7 of 32, phase 0.1875"), reply);
            assertTrue(reply.contains("late-spring here (north)"), reply);
            assertTrue(reply.contains("late-autumn"), reply);
        }
    }

    @Test void displayedDateRoundTripsThroughSetDayAndPhaseFromEitherHemisphere() {
        for (Topology topology : Topology.values()) {
            for (int d = 0; d < Year.DAYS; d++) {
                for (long offset : new long[]{0, 12_000, 23_980}) {
                    long now = d * Year.TICKS_A_DAY + offset;
                    var snap = new Seasons.Snapshot(now, 0, SeasonCalendar.identity());
                    var state = SeasonSetPlan.northStateFor(SeasonSetPlan.State.at(0), snap.calendar(), now, topology);
                    for (double lat : new double[]{-.6, .6}) {
                        var here = Target.of(topology, Request.HERE, lat);
                        var text = SeasonCommands.queryCalendar(topology, snap, here, 0, 0);
                        var date = DATE.matcher(text);
                        assertTrue(date.find(), text);
                        int day = Integer.parseInt(date.group(1));
                        double phase = Double.parseDouble(date.group(2));
                        assertInstanceOf(SeasonSetPlan.AlreadyThere.class, SeasonSetPlan.planSetNorthDay(state, day, false), text);
                        assertInstanceOf(SeasonSetPlan.AlreadyThere.class, SeasonSetPlan.planSetNorthPhase(state, phase, false), text);
                        assertTrue(text.endsWith(SeasonHemisphere.queryLine(topology, snap.calendar().phaseExact(now), here) + "."));
                    }
                }
            }
        }
    }
}
