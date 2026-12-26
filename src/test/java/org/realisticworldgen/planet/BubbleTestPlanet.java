package org.realisticworldgen.planet;

import org.realisticworldgen.planet.riverform.RiverFormOptions;

/** The original spill basins, as reconstructed for worlds from before the shelf changes. */
public final class BubbleTestPlanet {
    private BubbleTestPlanet() {}

    public static PlanetModel original(long seed, PlanetConfig config) {
        return new PlanetModel(seed, config, ignored -> {}, RiverFormOptions.PRODUCTION, false);
    }
}
