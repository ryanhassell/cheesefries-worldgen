package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.client.season.SeasonClientClock.State;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.atmosphere.*;
import org.realisticworldgen.planet.season.*;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.client.PlanetMapClimate.season;

class PlanetMapClimateTests {
    private static final int SIDE = 16384;

    private static SeasonLocal.Cell cell(double latitude, byte mode) {
        return SeasonLocal.quantise(0, 0, 0, 13, 0, 0, false, false, false, false, 0, mode, latitude, 63);
    }

    @Test void signedLatitudeAndActualCalendarDriveOppositeSeasons() {
        var window = new SeasonWindow(SIDE, 32, false, 16, 15, 1, 2, 0, new SeasonLocal.Cell[]{
                cell(.25, SeasonLaws.TEMPERATE), cell(-.25, SeasonLaws.TEMPERATE)});
        for (int i = 0; i < 4; i++) {
            String[] phases = {"Spring", "Summer", "Autumn", "Winter"};
            var clock = new State(i * Year.TICKS / 4 - 1, 10, 1000, false, true);
            assertEquals(phases[i], season(window, clock, 11, SIDE, 0, -1));
            assertEquals(phases[(i + 2) % 4], season(window, clock, 11, SIDE, 0, 0));
            assertEquals("", season(window, clock, 11, SIDE, 512, 0));
        }
        assertEquals("", season(window, new State(0, 10, 0, false, false), 10, SIDE, 0, 0));
        assertEquals("", season(window, new State(0, 10, 0, true, true), 10, SIDE, 0, 0));
    }

    @Test void noInventedFourSeasonCycleOrOceanFallback() {
        var window = new SeasonWindow(SIDE, 32, true, 31, 16, 3, 1, 0, new SeasonLocal.Cell[]{
                cell(.02, SeasonLaws.TROPICAL), cell(-.1, SeasonLaws.ASEASONAL), null});
        var clock = new State(0, 0, 0, false, true);
        assertEquals("Tropical", season(window, clock, 10, SIDE, 8191, 0));
        assertEquals("Aseasonal", season(window, clock, 10, SIDE, -8192, 0));
        assertEquals("", season(window, clock, 10, SIDE, -7680, 0));
        assertEquals("", season(window, clock, 5000, SIDE, -8192, 0));
        assertEquals("", season(window, null, 10, SIDE, -8192, 0));
        assertEquals("", season(null, clock, 10, SIDE, -8192, 0));
    }

    private static AtlasSample atlas(int chunk, int height) {
        return new AtlasSample(chunk, 0, height, height, 0, 0, "minecraft:plains",
                333, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0).publicView();
    }

    private static AtmosphereNow now(int heat, int health, boolean held) {
        var grid = new AtmosGrid(1, 32, 512, 1, SIDE, Topology.BOUNDED);
        var field = new AtmosState(1, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        Arrays.fill(d.hMeanY, 63);
        Arrays.fill(field.ts, heat);
        Arrays.fill(d.tDay, heat);
        var frame = WeatherFrame.window(FrameQuantizer.build(field, d, grid, 847, 0, 0, health), 16, 16, 1);
        return new AtmosphereNow(true, 847, 1, 100, 100, 0, 1, 1, held, frame, frame, 0, 0,
                AtmosphereNow.Player.CALM, AtmosphereNow.Player.CALM, List.of(), List.of());
    }

    @Test void liveAirUsesVisitedElevationAndRefreshesWithTheFrame() {
        var display = new PlanetMapClimate();
        var live = now(20, 0, false);
        assertEquals(0, atlas(0, 63).temperature());
        assertEquals("Air 20\u00b0C", display.temperature(live, SIDE, atlas(0, 63), 0, 0));
        assertEquals("Air 11\u00b0C", display.temperature(live, SIDE, atlas(0, 163), 0, 0));
        assertEquals("Air -8\u00b0C", display.temperature(now(-8, 0, false), SIDE, atlas(0, 63), 0, 0));
    }

    @Test void missingHeldAndOutOfWindowSamplesStayBlank() {
        var display = new PlanetMapClimate();
        for (var state : List.of(AtmosphereNow.EMPTY, now(20, 3, false), now(20, 0, true)))
            assertEquals("", display.temperature(state, SIDE, atlas(0, 63), 0, 0));
        var live = now(20, 0, false);
        assertEquals("", display.temperature(live, SIDE, atlas(1, 63), 0, 0));
        assertEquals("", display.temperature(live, SIDE, atlas(64, 63), 1024, 0));
        assertEquals("", display.temperature(live, SIDE, null, 0, 0));
        assertEquals("", display.temperature(live, SIDE * 2, atlas(0, 63), 0, 0));
    }
}
