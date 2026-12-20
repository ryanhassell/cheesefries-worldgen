package org.realisticworldgen.client;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.atmosphere.AtmosDiagnostics;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.AtmosphereNow;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CloudLightingWindowTests {
    private static WeatherFrame frame(Topology topology) {
        var grid = AtmosGrid.of(new PlanetConfig(16384, 128, 32, .70, 1, .45, 63, topology, true));
        return FrameQuantizer.build(new AtmosState(0, 1, grid.count()), new AtmosDiagnostics(grid.count()),
                grid, 1, .25f, .5f, 0);
    }

    private static void publish(WeatherFrame a, WeatherFrame b, double alpha, float darkness) {
        // A dry overcast still affects cloud lighting independently of liquid display.
        var camera = new AtmosphereNow.Player(0, 0, 0, 0, 0, darkness, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        AtmosphereView.publishForTest(new AtmosphereNow(true, a.sourceId(), 1, 1, 1, 0, 1, 1, false,
                a, b, alpha, 0, camera, camera, List.of(), List.of()));
    }

    @AfterEach void clear() { AtmosphereView.forget(); }

    @Test void onlyContributingWindowsMayDarkenTheCloudFrame() {
        var grid = frame(Topology.BOUNDED);
        var west = WeatherFrame.packetWindow(grid, 16, 16);
        var east = WeatherFrame.packetWindow(grid, 17, 16);
        double edge = west.blockX(west.originX()) + (west.cellsX() - .5) * west.cellWidth();
        publish(west, east, 0, .95f);
        assertEquals(.95f, AtmosphereFacade.cloudDarkness(edge - .125, 0));
        assertEquals(0, AtmosphereFacade.cloudDarkness(edge, 0));
        assertEquals(.95f, AtmosphereFacade.skyDarkness());
        publish(west, east, .5, .95f);
        assertEquals(.95f, AtmosphereFacade.cloudDarkness(edge - .125, 0));
        assertEquals(0, AtmosphereFacade.cloudDarkness(edge + .125, 0));
        publish(west, east, 1, .42f);
        assertEquals(.42f, AtmosphereFacade.cloudDarkness(edge + .125, 0));
        assertEquals(0, AtmosphereFacade.rain());
        AtmosphereView.forget();
        assertEquals(0, AtmosphereFacade.cloudDarkness(.125, 0));
    }

    @Test void wrappedOvercastKeepsItsLightAndAnUncoveredColumnIsClear() {
        var west = WeatherFrame.packetWindow(frame(Topology.WRAPPED), 0, 16);
        double half = west.globalCellsX() * west.cellWidth() / 2;
        publish(west, west, .5, .72f);
        for (double x : new double[]{-half, half, 3 * half}) {
            assertEquals(.72f, AtmosphereFacade.cloudDarkness(x, 0));
        }
        assertEquals(0, AtmosphereFacade.cloudDarkness(.125, 0));
        assertEquals(.72f, AtmosphereFacade.skyDarkness());
    }
}
