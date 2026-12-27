package org.realisticworldgen.fabric.season;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.season.SeasonField;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class FrogPublicationTests {
    private final PlanetModel model = new PlanetModel(847,
            new PlanetConfig(4096, 32, 8, .7, 1, .45, 63, PlanetConfig.Topology.BOUNDED, true));
    private final int cell = model.grid.cellAt(-103.5, 104.5);
    private final BlockPos site = new BlockPos(-104, Math.round(model.height(cell)), 104);

    private SeasonService.Published page(double week) {
        var field = new SeasonField(new SeasonField.Climate() {
            public int cells() {return 1;}
            public double seasonLatitude(int i) {return model.grid.latitude(cell);}
            public double dailyMeanC(int i, long tick) {return 12;}
            public double annualRainMm(int i) {return 300;}
        });
        field.setState(0, 12, week, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        int[] index = new int[model.grid.count];
        Arrays.fill(index, -1);
        index[cell] = 0;
        return new SeasonService.Published(field, 0, 0, new int[]{cell}, index);
    }

    @Test void decisionsFollowTheLatestWeekEvenWithTheSameClockAndReusedFieldBuffers() {
        var cold = page(2);
        var warm = page(7);
        for (var current : new SeasonService.Published[]{cold, warm, cold}) {
            double week = FaunaClimate.currentWeek(model, site, 0, current);
            assertEquals(FaunaClimate.lapse(current.field().tWeek(0), model.height(cell), site.getY()), week);
            assertEquals(current == cold, FrogBrumation.discardable(week, false, 33));
            assertEquals(current == warm, FrogBrumation.spawnAllowed(week));
            assertEquals(current == warm, FrogBrumation.frogspawnAllowed(week));
            assertEquals(FaunaClimate.lapse(current.field().tWeek(0), model.height(cell), site.getY() + 42),
                    FaunaClimate.currentWeek(model, site.above(42), 0, current));
        }
    }

    @Test void noFieldOpenWaterAndInvalidSamplesUseTheSameSixPointFallback() {
        var sea = page(2);
        sea.landIndexOfCell()[cell] = -1;
        var badDay = page(2);
        badDay.field().setState(0, Double.NaN, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        for (var missing : new SeasonService.Published[]{null, sea, badDay, page(Double.NaN)}) {
            for (long tick : new long[]{0, 438000, 678000}) {
                assertEquals(FaunaClimate.atModel(model, tick, site).tWeek(),
                        FaunaClimate.currentWeek(model, site, tick, missing));
            }
        }
    }
}
