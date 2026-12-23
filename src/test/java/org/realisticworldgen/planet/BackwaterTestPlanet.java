package org.realisticworldgen.planet;

import org.realisticworldgen.planet.riverform.RiverFormOptions;

/** Recreate the pre-shelf survey using the same generator as old-world recovery. */
public final class BackwaterTestPlanet {
    private BackwaterTestPlanet() {}

    public static PlanetModel medium847() {
        return new PlanetModel(847, PlanetConfig.Size.MEDIUM.config(), ignored -> {},
                RiverFormOptions.PRODUCTION, false);
    }
}
