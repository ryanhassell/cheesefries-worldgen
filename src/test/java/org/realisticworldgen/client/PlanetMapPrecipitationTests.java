package org.realisticworldgen.client;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.atmosphere.*;

import static org.junit.jupiter.api.Assertions.*;

class PlanetMapPrecipitationTests {
    private static final int SIDE = 16384;
    private final PlanetMapClimate display = new PlanetMapClimate();

    private static AtlasSample survey(int y) {
        return new AtlasSample(0, 0, y, y, 0, 0, "minecraft:plains",
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0).publicView();
    }

    private static WeatherFrame frame(int step, int surface, int upper, int hail) {
        var grid = new AtmosGrid(1, 32, 512, 1, SIDE, Topology.BOUNDED);
        var state = new AtmosState(step, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        Arrays.fill(d.hMeanY, 64);
        Arrays.fill(d.precip, .015f);
        Arrays.fill(d.tDay, surface);
        Arrays.fill(state.ts, surface);
        Arrays.fill(state.ta, upper);
        Arrays.fill(d.rainFrac, (float) AtmosColumn.liquidFraction(upper, surface));
        Arrays.fill(d.freezing, AtmosColumn.freezing(upper, surface));
        if (hail > 0) {
            var cell = new ConvectiveCell();
            cell.id = 28;
            cell.life = 18000;
            cell.age = 6000;
            cell.kind = ConvectiveCell.Kind.THUNDER;
            cell.stage = ConvectiveCell.Stage.MATURE;
            cell.r = 800;
            cell.hailMm = hail;
            state.cells.add(cell);
            d.setCoreRate(cell.id, .004);
        }
        return WeatherFrame.window(FrameQuantizer.build(state, d, grid, 847, 0, 0, 0), 16, 16, 2);
    }

    private static AtmosphereNow live(WeatherFrame f, boolean held) {
        return new AtmosphereNow(true, 847, 1, f.tick(), f.tick(), 0, 1, 1, held,
                f, f, 0, 0, AtmosphereNow.Player.CALM, AtmosphereNow.Player.CALM, List.of(), List.of());
    }

    @Test void sameWarmLayerCanGiveRainGlazeOrPelletsAtDifferentHeights() {
        var now = live(frame(1, 6, -8, 0), false);
        var low = display.observe(now, SIDE, survey(64), 0, 0);
        assertEquals("Rain", low.phase());
        assertSame(low, display.observe(now, SIDE, survey(64), 0, 0));
        assertEquals("Freezing rain", display.observe(now, SIDE, survey(150), 0, 0).phase());
        assertEquals("Sleet", display.observe(now, SIDE, survey(240), 0, 0).phase());
        var cold = live(frame(2, 6, -18, 0), false);
        assertEquals("Snow", display.observe(cold, SIDE, survey(240), 0, 0).phase());
    }

    @Test void mixedFallAndHailUseDeliveredRatesAndTheLocalShaft() {
        var mix = live(frame(1, 0, -16, 0), false);
        assertEquals("Rain and snow", display.observe(mix, SIDE, survey(64), 0, 0).phase());
        var hail = live(frame(2, 10, -6, 12), false);
        assertEquals("Hail 12 mm", display.observe(hail, SIDE, survey(64), 0, 0).phase());
        assertEquals("Rain", display.observe(live(frame(3, 10, -6, 3), false), SIDE, survey(64), 0, 0).phase());
        assertEquals("", PlanetMapClimate.phase(new WeatherSample()));
    }

    @Test void aLightShaftCanDeliverHailButAnEmptyOrSnowDominantColumnCannot() {
        var point = new WeatherSample();
        point.hailMm = 6;
        assertEquals("", PlanetMapClimate.phase(point));
        point.rainIntensity = .006f;
        point.rainMmPerTick = .0001f;
        assertEquals("Hail 6 mm", PlanetMapClimate.phase(point));
        point.snowIntensity = .2f;
        point.snowMmPerTick = .0037f;
        assertEquals("Snow", PlanetMapClimate.phase(point));
    }

    @Test void noLocalClaimsFromAnOldFrameOrAnotherSurveyChunk() {
        var f = frame(1, -2, -8, 0);
        var valid = live(f, false);
        assertEquals("Freezing rain", display.observe(valid, SIDE, survey(64), 0, 0).phase());
        assertEquals("", display.observe(valid, SIDE, survey(64), 16, 0).phase());
        assertEquals("", display.observe(live(f, true), SIDE, survey(64), 0, 0).phase());
        assertEquals("", display.observe(valid, SIDE, null, 0, 0).phase());
        assertEquals("", display.observe(AtmosphereNow.EMPTY, SIDE, survey(64), 0, 0).phase());
    }
}
