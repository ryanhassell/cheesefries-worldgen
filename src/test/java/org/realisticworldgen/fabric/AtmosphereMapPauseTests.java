package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereService.AtmosphereSnapshot;
import org.realisticworldgen.fabric.AtmosphereService.Health;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.atmosphere.AtmosDiagnostics;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereMapPackets.*;

class AtmosphereMapPauseTests {
    private static final long PAUSE = 10_200;
    private static final Request WORLD = new Request(1, 0, 0, 8192);

    private static WeatherFrame frame(int beforeTurn, PlanetConfig.Topology topology) {
        var grid = new AtmosGrid(1, 16, 512, 4, 8192, topology);
        long tick = Year.TICKS - beforeTurn * 100L;
        var state = new AtmosState(tick / 100, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        for (int i = 0; i < grid.count(); i++) {
            d.precip[i] = .04f;
            d.rainFrac[i] = i < 128 ? 1 : 0;
            d.tDay[i] = state.ts[i] = i < 128 ? 15 : -12;
            state.ta[i] = i < 128 ? 8 : -18;
            d.cloudLow[i] = .8f;
            d.hMeanY[i] = 63;
        }
        return FrameQuantizer.build(state, d, grid, 847, Year.phase(tick), Year.withinDay(tick), 0);
    }

    private static AtmosphereSnapshot snapshot(Health health, PlanetConfig.Topology topology) {
        var c = frame(3, topology);
        return new AtmosphereSnapshot(health, "test", frame(5, topology), frame(4, topology), c, c.step(),
                c.tick(), c.tick() - 200, PAUSE, 3, 0, 0, 0, 0, 0, 0, 0, null, null, null);
    }

    @Test void freshRepliesFadePausedRainAndSnowWithTheServerAcrossYearEnd() {
        for (var topology : new PlanetConfig.Topology[]{PlanetConfig.Topology.BOUNDED, PlanetConfig.Topology.WRAPPED}) {
            var s = snapshot(Health.PAUSED, topology);
            assertTrue(served(true, true, s));
            long end = s.frameAhead().tick();
            var initial = answer(WORLD, "test", end, s, PAUSE);
            for (int age : new int[]{0, 600, 1200, 5900}) {
                var p = answer(WORLD, "test", end + age, s, PAUSE + age);
                assertEquals(end + age, p.weatherTick());
                assertEquals(age, p.ageTicks());
                for (int z : new int[]{2, 13}) {
                    var sample = AtmosphereWeatherAdapter.sampleAt(s, 256, 65, s.frameAhead().blockZ(z), 63, end + age, null);
                    var n = AtmosphereWeatherAdapter.naturalOf(sample, s, PAUSE + age);
                    double fade = (n.rain() + n.snow()) / (sample.rainIntensity + sample.snowIntensity);
                    assertTrue(initial.strength(8, z) > 100);
                    assertEquals(initial.strength(8, z) * fade, p.strength(8, z), 2.5);
                    if (age >= 1200) assertEquals(0, p.strength(8, z));
                    assertEquals(z == 2 ? RAIN : SNOW, p.phase(8, z));
                    assertEquals(initial.lowCloud(8, z), p.lowCloud(8, z));
                }
            }
        }
    }

    @Test void weatherClockJumpAloneCannotExpireAHealthyOrCatchingUpMap() {
        for (var health : new Health[]{Health.RUNNING, Health.CATCHING_UP, Health.PAUSED}) {
            var s = snapshot(health, PlanetConfig.Topology.BOUNDED);
            long end = s.frameAhead().tick();
            var initial = answer(WORLD, "test", end, s, PAUSE);
            var held = answer(WORLD, "test", end + 4 * Year.TICKS_A_DAY, s,
                    health == Health.PAUSED ? PAUSE : PAUSE + 6000);
            assertArrayEquals(initial.layers(), held.layers());
        }
    }
}
