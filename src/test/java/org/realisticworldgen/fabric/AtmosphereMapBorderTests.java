package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.atmosphere.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereMapPackets.*;

class AtmosphereMapBorderTests {
    private static final int SIDE = 16384, HALF = SIDE / 2;

    private static WeatherFrame markers(Topology topology, int x, int z) {
        var grid = new AtmosGrid(1, 32, 512, 1, SIDE, topology);
        var state = new AtmosState(1, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        d.motionScale = 1;
        var cell = new ConvectiveCell();
        cell.id = 1;
        cell.kind = ConvectiveCell.Kind.THUNDER;
        cell.x = x;
        cell.z = z;
        cell.r = 225;
        cell.age = 100;
        cell.life = 2400;
        state.cells.add(cell);
        var low = new SynopticSystem();
        low.id = 2;
        low.x = x;
        low.z = z;
        low.dpPeak = -8;
        low.coreRadius = 9000;
        low.age = 100;
        low.life = 12000;
        state.systems.add(low);
        var cyclone = new TropicalCyclone();
        cyclone.id = 3;
        cyclone.stage = TropicalCyclone.Stage.HURRICANE;
        cyclone.rmw = 448;
        cyclone.vmax = 52;
        cyclone.b = 1.8;
        cyclone.x = x;
        cyclone.z = z;
        cyclone.age = 1100;
        state.cyclones.add(cyclone);
        return FrameQuantizer.build(state, d, grid, 847, 0, 0, 0);
    }

    private static void check(State packet, double x, double z) {
        assertEquals(2, packet.stormCount());
        assertTrue(packet.storm(0).vortex());
        assertFalse(packet.storm(1).vortex());
        for (int i = 0; i < 2; i++) {
            assertEquals(x, packet.storm(i).x());
            assertEquals(z, packet.storm(i).z());
        }
        assertEquals(x, packet.pressure(0).x());
        assertEquals(z, packet.pressure(0).z());
    }

    @Test void zoomingOutKeepsTheLastPlayableBlockOnTheSameSideOfTheSeam() {
        for (var topology : new Topology[]{Topology.BOUNDED, Topology.WRAPPED}) {
            var frame = markers(topology, HALF - 1, HALF - 1);
            check(build(new Request(1, HALF - 1, HALF - 1, 512), "test", frame.tick(), frame), HALF - 1, HALF - 1);
            check(build(new Request(2, 0, 0, SIDE), "test", frame.tick(), frame), HALF - 2, HALF - 2);
        }
    }

    @Test void aDepartedSystemMustNotRoundBackIntoTheBoundedWorld() {
        var frame = markers(Topology.BOUNDED, -HALF - 1, -HALF - 1);
        check(build(new Request(1, 0, 0, SIDE), "test", frame.tick(), frame), -HALF - 2, -HALF - 2);
    }

    @Test void exactBordersAndOrdinaryNearestRoundingStayUnchanged() {
        for (int x : new int[]{-HALF, 1001, HALF}) {
            var frame = markers(Topology.BOUNDED, x, 0);
            check(build(new Request(1, 0, 0, SIDE), "test", frame.tick(), frame), x == 1001 ? 1002 : x, 0);
        }
    }
}
