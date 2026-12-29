package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverRapidBeds;
import org.realisticworldgen.planet.RiverTypes;
import org.realisticworldgen.planet.Sediment;
import org.realisticworldgen.planet.SodaLakes;

import static org.junit.jupiter.api.Assertions.*;

class MeanderLakeBedTests {
    @Test void pointBarsStopWhereTheLakeOwnsTheBed() {
        var model = new PlanetModel(847, PlanetConfig.Size.SMALL.config(), s -> {}, true, true, true, true);
        SodaLakes.configureInletBeds(model, true);
        check(model);
    }

    static void check(PlanetModel model) {
        // A tributary junction and a bend entirely inside a lake. Both share the river's plane.
        var junction = bed(model, 3109, -1048);
        var bend = bed(model, 2460, -1629);
        for (var c : new RiverBedPainters.Column[]{junction, bend}) {
            assertTrue(RiverTypes.standingWater(model, c.x, c.z, c.sample));
            assertFalse(SmallMeanderBedPainter.pointBarBed(c));
        }
        assertEquals(Sediment.SILT, LegacyBedPainter.sediment(junction));
        assertEquals(Sediment.CLAY, LegacyBedPainter.sediment(bend));

        // A flowing inner bank still gets its one-block bar.
        var river = bed(model, 6062, 1084);
        assertFalse(RiverTypes.standingWater(model, river.x, river.z, river.sample));
        assertTrue(SmallMeanderBedPainter.pointBarBed(river));
        river.depth = 1;
        assertFalse(SmallMeanderBedPainter.pointBarBed(river));
    }

    private static RiverBedPainters.Column bed(PlanetModel model, int x, int z) {
        var s = model.column(x, z);
        assertTrue(s.channelDistance() > .5 && s.channelDistance() < 1);
        assertEquals(s.riverWater(), s.water());
        assertTrue(s.top(63) < s.water());
        return new RiverBedPainters.Column(model, null, s, x, z, 63, null, null, false, null, null, false,
                RiverRapidBeds.at(model, x, z, s), null);
    }
}
