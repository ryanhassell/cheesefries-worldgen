package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.atmosphere.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereMapPackets.*;

class AtmosphereMapSeamTests {
    private static final int SIDE = 16384;

    static WeatherFrame front(Topology topology, boolean markers) {
        var grid = new AtmosGrid(1, 32, 512, 1, SIDE, topology);
        var state = new AtmosState(1, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        d.motionScale = 1;
        for (int i = 0; i < d.count; i++) {
            if (i % 32 < 16) {
                d.cloudLow[i] = 1;
                d.precip[i] = .04f;
                d.rainFrac[i] = 1;
            }
            if (i / 32 < 16) d.cloudHigh[i] = 1;
        }
        if (markers) {
            for (int x : new int[]{0, 8172}) {
                var cell = new ConvectiveCell();
                cell.id = x + 1;
                cell.kind = ConvectiveCell.Kind.THUNDER;
                cell.x = x;
                cell.r = 225;
                cell.age = 100;
                cell.life = 2400;
                state.cells.add(cell);
                var low = new SynopticSystem();
                low.id = x + 2;
                low.x = x;
                low.dpPeak = -8;
                low.coreRadius = 9000;
                low.age = 100;
                low.life = 12000;
                state.systems.add(low);
            }
            var cyclone = new TropicalCyclone();
            cyclone.id = 3;
            cyclone.stage = TropicalCyclone.Stage.HURRICANE;
            cyclone.rmw = 448;
            cyclone.vmax = 52;
            cyclone.b = 1.8;
            cyclone.x = -8172;
            cyclone.z = 256;
            cyclone.age = 1100;
            state.cyclones.add(cyclone);
        }
        return FrameQuantizer.build(state, d, grid, 847, 0, 0, 0);
    }

    static State view(WeatherFrame frame, int x, int z, int width) {
        return build(new Request(1, x, z, width), "test", frame.tick(), frame);
    }

    @Test void aOneBlockPanCannotSlideTheFrontByAWholeWeatherCell() {
        var f = front(Topology.WRAPPED, false);
        var globe = view(f, 0, 0, SIDE);
        for (int width : new int[]{SIDE, SIDE - 1, SIDE - 512}) {
            for (int x : new int[]{-8192, -7937, -7936, 7935, 7936, 8191}) {
                var p = view(f, x, -x - 1, width);
                assertEquals(SIDE, p.span());
                assertEquals(0, p.centerX());
                assertEquals(0, p.centerZ());
                assertArrayEquals(globe.layers(), p.layers());
            }
        }
    }

    @Test void cycloneCellAndPressureStayAnchoredButStillRankNearTheCamera() {
        var f = front(Topology.WRAPPED, true);
        var globe = view(f, 0, 0, SIDE);
        assertEquals(0, globe.storm(1).x());
        for (int x : new int[]{-8192, -7937, 7936, 8191}) {
            var p = view(f, x, 0, SIDE);
            assertEquals(CYCLONE, p.storm(0).kind());
            assertEquals(-8172, p.storm(0).x());
            assertEquals(256, p.storm(0).z());
            assertEquals(8172, p.storm(1).x());
            assertEquals(8172, p.pressure(0).x());
            assertArrayEquals(globe.layers(), p.layers());
        }
    }

    @Test void boundedAndPartialWindowsRetainTheirRequestedCentres() {
        var edge = view(front(Topology.BOUNDED, false), 8191, -8192, SIDE);
        assertEquals(8191, edge.centerX());
        assertEquals(-8192, edge.centerZ());
        var detail = view(front(Topology.WRAPPED, false), -7680, 1024, 512);
        assertTrue(detail.span() < SIDE);
        assertEquals(-7680, detail.centerX());
        assertEquals(1024, detail.centerZ());
    }
}
