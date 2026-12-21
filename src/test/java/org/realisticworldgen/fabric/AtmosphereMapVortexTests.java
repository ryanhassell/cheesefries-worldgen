package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereService.AtmosphereSnapshot;
import org.realisticworldgen.fabric.AtmosphereService.Health;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.atmosphere.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereMapPackets.*;

class AtmosphereMapVortexTests {
    private static final int SIDE = 16384;
    private static final Request ALL = new Request(1, 0, 0, SIDE);

    private static WeatherFrame frame(int step, int x, Topology topology, int wind, Tornado.Kind kind, int cells) {
        var grid = new AtmosGrid(1, 32, 512, 1, SIDE, topology);
        var state = new AtmosState(step, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        d.motionScale = 1;
        if (wind > 0) {
            var c = new TropicalCyclone();
            c.id = 1;
            c.stage = TropicalCyclone.Stage.HURRICANE;
            c.rmw = 448;
            c.vmax = wind;
            c.b = 1.8;
            c.x = x;
            c.z = 256;
            c.vx = 10;
            c.age = 1000 + step * 100;
            state.cyclones.add(c);
        }
        if (kind != null) {
            var t = new Tornado();
            t.id = 2;
            t.kind = kind;
            t.stage = Tornado.Stage.MATURE;
            t.v = 52;
            t.rc = 18;
            t.x = x;
            t.z = 256;
            t.vx = 10;
            t.age = step * 100;
            t.life = 12000;
            t.funnelReach = 1;
            t.touchdown = true;
            state.tornadoes.add(t);
        }
        for (int i = 0; i < cells; i++) {
            var parent = new ConvectiveCell();
            parent.id = i + 10;
            parent.kind = ConvectiveCell.Kind.SUPERCELL;
            parent.r = 180;
            parent.life = 2400;
            state.cells.add(parent);
        }
        return FrameQuantizer.build(state, d, grid, 847, 0, 0, 0);
    }

    private static State at(WeatherFrame a, WeatherFrame b, long target) {
        var s = new AtmosphereSnapshot(Health.RUNNING, "", a, b, b, 2, 100, 100,
                Long.MIN_VALUE, 2, 0, 0, 0, 0, 0, 0, 0, null, null, null);
        return answer(ALL, "fixture", target, s);
    }

    @Test void hurricaneEyeAndShieldDoNotInventRainOrLeakPastTheBoundedEdge() {
        var f = frame(1, 256, Topology.BOUNDED, 52, null, 0);
        var p = build(ALL, "fixture", 100, f);
        assertEquals(1, p.stormCount());
        var eye = p.storm(0);
        assertEquals(CYCLONE, eye.kind());
        assertEquals(52, eye.strength());
        assertEquals(f.vortices()[0].r17(), eye.radius());
        assertEquals(256, eye.x());
        assertTrue(p.lowCloud(16, 16) < p.lowCloud(17, 16));
        assertEquals(255, p.highCloud(17, 16));
        assertTrue(p.highCloud(20, 16) > 0 && p.highCloud(20, 16) < 255);
        assertEquals(0, p.highCloud(22, 16));
        for (int z = 0; z < p.grid(); z++)
            for (int x = 0; x < p.grid(); x++) assertEquals(0, p.strength(x, z));
        var edge = build(ALL, "fixture", 100, frame(1, 7936, Topology.BOUNDED, 52, null, 0));
        assertEquals(0, edge.highCloud(0, 16));
        assertEquals(255, build(ALL, "fixture", 100, frame(1, 7936, Topology.WRAPPED, 52, null, 0)).highCloud(0, 16));
    }

    @Test void remoteEyeCanSupplyCloudButNeverAnOffMapIconAtCloseZoom() {
        var f = frame(1, 1280, Topology.BOUNDED, 52, null, 0);
        var close = build(new Request(1, 0, 256, 64), "fixture", 100, f);
        assertEquals(0, close.stormCount());
        assertEquals(255, close.highCloud(close.grid() / 2, close.grid() / 2));
        var far = build(new Request(1, -7200, 256, 64), "fixture", 100, f);
        assertArrayEquals(new byte[far.layers().length], far.layers());
    }

    @Test void movingFunnelUsesTheWindCentreAndDoesNotMakeUpACloud() {
        for (var kind : Tornado.Kind.values()) {
            var a = frame(1, 0, Topology.BOUNDED, 0, kind, 0);
            var b = frame(2, 50, Topology.BOUNDED, 0, kind, 0);
            var expected = new ArrayList<VortexView>();
            for (int t : new int[]{100, 150, 200}) {
                WeatherSampler.vortices(a, b, 0, 0, SIDE, t, expected);
                var p = at(a, b, t);
                assertEquals(1, p.stormCount());
                var mark = p.storm(0);
                assertEquals(kind == Tornado.Kind.WATERSPOUT ? WATERSPOUT : TORNADO, mark.kind());
                assertEquals(expected.getFirst().kind, mark.age());
                assertEquals(expected.getFirst().cx, mark.x(), SIDE / OFFSET_UNITS / 2);
                assertEquals(expected.getFirst().cz, mark.z(), SIDE / OFFSET_UNITS / 2);
                assertEquals(18, mark.radius());
                assertEquals(0, mark.flash());
                assertArrayEquals(new byte[p.grid() * p.grid() * LAYERS], p.layers());
            }
        }
    }

    @Test void expiredOrUnconfirmedVorticesCannotBecomePhantomWarnings() {
        var a = frame(1, 0, Topology.BOUNDED, 0, null, 0);
        var b = frame(2, 0, Topology.BOUNDED, 52, Tornado.Kind.TORNADO, 0);
        assertEquals(0, at(a, b, 149).stormCount());
        assertEquals(2, at(a, b, 150).stormCount());
        var gone = frame(3, 0, Topology.BOUNDED, 0, null, 0);
        assertEquals(0, at(b, gone, 251).stormCount());
        assertEquals(0, at(b, gone, 300).stormCount());
        assertEquals(0, at(b, gone, 12000).stormCount());
    }

    @Test void wrappedMotionAndStaleHoldKeepTheirRealPositions() {
        var a = frame(1, 8172, Topology.WRAPPED, 52, null, 0);
        var b = frame(2, -8172, Topology.WRAPPED, 52, null, 0);
        var mark = at(a, b, 175).storm(0);
        assertEquals(-8182, mark.x(), 1);
        assertEquals(10, mark.vx());
        var held = at(a, b, 12000).storm(0);
        assertEquals(-8172, held.x(), 1);
        assertEquals(0, held.vx());
    }

    @Test void parentsAloneNeverBecomeVorticesAndCannotCrowdThemOut() {
        var normal = frame(1, 500, Topology.BOUNDED, 0, null, MAX_CELLS);
        var control = build(ALL, "fixture", 100, normal);
        assertArrayEquals(cells(normal.cells(), 0, 0, SIDE, SIDE, false), control.cells());
        assertFalse(control.storm(0).vortex());
        var f = frame(1, 500, Topology.BOUNDED, 52, Tornado.Kind.TORNADO, MAX_CELLS);
        var packet = build(ALL, "fixture", 100, f);
        assertEquals(MAX_CELLS * CELL_BYTES, packet.cells().length);
        assertTrue(packet.storm(0).vortex());
        assertTrue(packet.storm(1).vortex());
        assertArrayEquals(Arrays.copyOf(control.cells(), (MAX_CELLS - 2) * CELL_BYTES),
                Arrays.copyOfRange(packet.cells(), 2 * CELL_BYTES, MAX_CELLS * CELL_BYTES));
    }
}
