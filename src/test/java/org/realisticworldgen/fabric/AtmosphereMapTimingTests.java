package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereService.AtmosphereSnapshot;
import org.realisticworldgen.fabric.AtmosphereService.Health;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.atmosphere.AtmosDiagnostics;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.ConvectiveCell;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.SynopticSystem;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereMapPackets.*;

class AtmosphereMapTimingTests {
    private static final int SIDE = 16384;
    private static final Request VIEW = new Request(1, 0, 0, 512);

    private static WeatherFrame frame(int step, int x, int speed, long source, Topology topology) {
        var grid = new AtmosGrid(1, 32, 512, 1, SIDE, topology);
        var state = new AtmosState(step, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        Arrays.fill(d.cloudLow, step * .2f);
        if (speed != 0) {
            var storm = new ConvectiveCell();
            storm.id = 7;
            storm.kind = ConvectiveCell.Kind.THUNDER;
            storm.x = x;
            storm.vx = speed;
            storm.r = 225;
            storm.age = 100 * step;
            storm.life = 2400;
            state.cells.add(storm);
            var low = new SynopticSystem();
            low.id = 8;
            low.z = -x;
            low.vz = -speed;
            low.coreRadius = 9000;
            low.dpPeak = -8;
            low.age = 100 * step;
            low.life = 12000;
            state.systems.add(low);
        }
        return FrameQuantizer.build(state, d, grid, source, 0, 0, 0);
    }

    private static WeatherFrame frame(int step, int x, int speed) {
        return frame(step, x, speed, 847, Topology.BOUNDED);
    }

    private static AtmosphereSnapshot snapshot(WeatherFrame a, WeatherFrame b, WeatherFrame ahead) {
        return new AtmosphereSnapshot(Health.RUNNING, "fixture", a, b, ahead, 3, 100, 100,
                Long.MIN_VALUE, 3, 0, 0, 0, 0, 0, 0, 0, null, null, null);
    }

    private static void position(State packet, double expected) {
        double tolerance = packet.span() / OFFSET_UNITS / 2;
        // Client drift at receipt. A full-side test here crosses a wrapped seam.
        double seconds = Math.min(60, packet.ageTicks() / 20.0);
        var storm = packet.storm(0);
        var pressure = packet.pressure(0);
        boolean wrapped = packet.span() == SIDE;
        assertEquals(0, offset(storm.x() + storm.vx() * seconds, expected, SIDE, wrapped), tolerance);
        assertEquals(0, offset(pressure.z() + pressure.vz() * seconds, -expected, SIDE, wrapped), tolerance);
    }

    @Test void reopenTracksSlowingStormAcrossPublication() {
        var a = frame(1, 0, 10);
        var b = frame(2, 50, 10);
        var ahead = frame(3, 90, 8);
        var before = snapshot(a, b, ahead);
        var after = snapshot(b, ahead, frame(4, 130, 8));
        position(answer(VIEW, "test", 150, before), 25);
        for (int t : new int[]{200, 201, 250, 299, 300}) {
            var p = answer(VIEW, "test", t, before);
            var q = answer(new Request(2, 0, 0, 512), "test", t, after);
            position(p, 50 + .4 * (t - 200));
            assertArrayEquals(p.cells(), q.cells());
            assertArrayEquals(p.systems(), q.systems());
            assertArrayEquals(p.layers(), q.layers());
            assertEquals(0, p.ageTicks());
            assertEquals(-8, p.pressure(0).hpa());
            assertEquals(2, q.token());
        }
    }

    @Test void sleepAndDelayedWorkerHoldTheLatestFrameWithoutClientDrift() {
        var snapshot = snapshot(frame(1, 0, 10), frame(2, 50, 10), frame(3, 90, 8));
        for (int t : new int[]{80, 301, 500, 13000, 120000}) {
            State p = answer(VIEW, "test", t, snapshot);
            position(p, t < 100 ? 0 : 90);
            assertEquals(t, p.weatherTick());
            assertEquals(t < 100 ? 0 : Math.min(65535, t - 300), p.ageTicks());
            assertEquals(t < 100 ? 51 : 153, p.lowCloud(0, 0));
            assertEquals(0, p.storm(0).vx());
            assertEquals(0, p.pressure(0).vz());
        }
        var resumed = answer(VIEW, "test", 250, snapshot);
        assertEquals(9, resumed.storm(0).vx());
        assertEquals(-9, resumed.pressure(0).vz());
    }

    @Test void expiredMarkersStayGoneAndForeignAheadCannotSupplyWeather() {
        var a = frame(1, 0, 10);
        var b = frame(2, 50, 10);
        var empty = frame(3, 0, 0);
        for (int t : new int[]{300, 301, 13000}) {
            var gone = answer(VIEW, "test", t, snapshot(a, b, empty));
            assertEquals(0, gone.stormCount());
            assertEquals(0, gone.pressureCount());
        }
        for (WeatherFrame other : new WeatherFrame[]{null, a, b, frame(3, 120, 14, 848, Topology.BOUNDED)}) {
            var held = answer(VIEW, "test", 13000, snapshot(a, b, other));
            position(held, 50);
            assertEquals(0, held.storm(0).vx());
            assertEquals(0, held.pressure(0).vz());
        }
    }

    @Test void interpolationTakesTheShortPathAcrossBothWrappedSeams() {
        var a = frame(1, 8172, 10, 847, Topology.WRAPPED);
        var b = frame(2, -8172, 8, 847, Topology.WRAPPED);
        var p = answer(new Request(1, 0, 0, SIDE), "test", 175, snapshot(a, b, null));
        position(p, -8182);
        assertEquals(8.5, p.storm(0).vx(), CELL_VELOCITY_STEP / 2);
        assertEquals(-8.5, p.pressure(0).vz());
    }
}
