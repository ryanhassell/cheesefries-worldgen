package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.atmosphere.AtmosDiagnostics;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.CellView;
import org.realisticworldgen.planet.atmosphere.FlashEvent;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WrappedFlashTests {
    private static WeatherFrame frame(PlanetConfig.Topology topology) {
        var grid = AtmosGrid.of(new PlanetConfig(65536, 512, 48, .70, 1, .45, 63, topology, true));
        var full = FrameQuantizer.build(new AtmosState(0, 100, grid.count()), new AtmosDiagnostics(grid.count()),
                grid, 847, .25f, .5f, 0);
        return WeatherFrame.packetWindow(full, grid.n() - 1, 0);
    }

    @Test void skyAndThunderUseTheSameNearbyStormAcrossBothAxes() {
        var f = new FlashEvent(40, -32760, 180, 32761, false, false, 7);
        var c = new CellView();
        c.x = (float) f.x();
        c.z = (float) f.z();
        c.flashPerMin = 6;
        for (var topology : List.of(PlanetConfig.Topology.WRAPPED, PlanetConfig.Topology.BOUNDED)) {
            var frame = frame(topology);
            boolean wraps = topology == PlanetConfig.Topology.WRAPPED;
            assertEquals(wraps, AtmosphereSkyMapping.flashNearby(List.of(c), 32766, -32765, frame));
            assertEquals(wraps ? AtmosphereFlashes.Action.SKY_FLASH : AtmosphereFlashes.Action.NONE,
                    AtmosphereFlashes.classify(f, 32766, -32765, true, frame));
            assertEquals(AtmosphereFlashes.Action.NONE, AtmosphereFlashes.classify(f, 32766, -32765, false, frame));
            assertEquals(AtmosphereFlashes.Action.NONE, AtmosphereFlashes.classify(f, 0, 0, true, frame));
        }
        c.flashPerMin = 0;
        assertFalse(AtmosphereSkyMapping.flashNearby(List.of(c), 32766, -32765, frame(PlanetConfig.Topology.WRAPPED)));
    }

    @Test void skyRangeAndThunderRangeRemainDistinct() {
        var frame = frame(PlanetConfig.Topology.WRAPPED);
        var c = new CellView();
        c.flashPerMin = 1;
        for (int distance : new int[]{6000, 6001, 10000, 10001}) {
            c.x = -32768 + distance - 1;
            var f = new FlashEvent(40, c.x, 180, 0, false, false, 7);
            assertEquals(distance <= 6000, AtmosphereFlashes.classify(f, 32767, 0, true, frame)
                    == AtmosphereFlashes.Action.SKY_FLASH);
            assertEquals(distance <= 10000, AtmosphereSkyMapping.flashNearby(List.of(c), 32767, 0, frame));
        }
    }

    @Test void delayedGroundStrikeUsesTheArrivalSideForDrawingAndVanillaSuppression() {
        var frame = frame(PlanetConfig.Topology.WRAPPED);
        var f = new FlashEvent(40, -32720, 180, 32722, true, false, 7);
        for (boolean real : new boolean[]{false, true}) {
            var q = new AtmosphereFlashes.Queue();
            q.offer(f, 40);
            q.drain(42, frame, -32766, 32766, (x, z, radius) -> fail(), (flash, x, z) -> fail());
            assertEquals(1, q.size());
            q.drain(43, frame, 32766, -32766, (x, z, radius) -> {
                assertEquals(32816, x);
                assertEquals(-32814, z);
                assertEquals(48, radius);
                return real;
            }, (flash, x, z) -> {
                assertSame(f, flash);
                assertEquals(32816, x);
                assertEquals(-32814, z);
            });
            assertEquals(real ? 0 : 1, q.drawn());
            assertEquals(real ? 1 : 0, q.dropped());
            assertEquals(0, q.size());
        }
    }
}
