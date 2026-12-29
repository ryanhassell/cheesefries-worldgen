package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverTypes;
import org.realisticworldgen.planet.riverform.RiverType;

import static org.junit.jupiter.api.Assertions.*;

class RiverRippleTests {
    private static final PlanetModel MODEL = new PlanetModel(847,
            new PlanetConfig(4096, 64, 12, .7, 1, .45, 63, PlanetConfig.Topology.BOUNDED, true));
    private static final int X = 367, Z = -1646;

    @Test void quietSandTroughStillLowersTheBedAtTheChunkEdge() {
        var s = MODEL.column(X, Z);
        var at = RiverTypes.where(MODEL, X, Z);
        assertEquals(RiverType.SAND_BED, MODEL.riverTypes().at(at.cell(), at.t()));
        assertEquals(0.0, s.rapid());
        var painted = RiverDecorPainters.read(MODEL, s, X, Z).sample();
        assertEquals(s.height() - 1, painted.height());
        assertEquals(s.water(), painted.water());
    }

    @Test void activeRapidOwnsItsBedEvenOnAnOtherwiseValidTrough() {
        // Hold the ripple axis, depth and reach fixed. Only the sampler's rapid flag changes.
        var rapid = rapidSample(false);
        assertEquals(rapid, RiverDecorPainters.read(MODEL, rapid, X, Z).sample());
    }

    @Test void keepTheFallingFaceAtASingleBlockRiser() {
        var step = rapidSample(true);
        var painted = RiverDecorPainters.read(MODEL, step, X, Z).sample();
        assertEquals(step.height() - 1, painted.height());
        assertEquals(step.fallingWater(), painted.fallingWater());
    }

    private static PlanetModel.Sample rapidSample(boolean falling) {
        var s = MODEL.column(X, Z);
        return new PlanetModel.Sample(s.height(), s.water(), s.temperature(), s.moisture(), s.continental(),
                s.age(), s.uplift(), s.flow(), s.basin(), s.plate(), s.sediment(), s.currentX(), s.currentZ(),
                s.channelDistance(), falling ? s.riverWater() - 1 : s.riverWater(),
                falling ? s.water() : s.fallingWater(), s.spray(), .5, s.upwelling(),
                s.productivity(), s.wetland(), s.sand());
    }
}
