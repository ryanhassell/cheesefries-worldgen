package org.realisticworldgen.client.clouds.map;

import org.realisticworldgen.client.clouds.CloudSource;

/** Cloud-space footprints and relief. The map ages the result, so pauses and packet
 * cadence cannot animate the texture. A and B consume identical column bounds. */
final class CloudForms {
    private CloudForms() {}

    // Short wavelengths separate puffs. Stretch high clouds into filaments
    // and bend the second octave with the first across world seams.
    static double threshold(long seed, int group, double x, double z, double width, double height) {
        boolean high = group == CloudSource.GROUP_HIGH;
        boolean mid = group == CloudSource.GROUP_MID;
        double sx = high ? .55 : mid ? 2.35 : 1.65;
        double sz = high ? 5.8 : mid ? 3.5 : 1.9;
        // Shear the entire high filament before stretching the two detail fields.
        // A gentle crosswind varies along its length and much more slowly across
        // neighbours. Use world coordinates and periods at every level of detail.
        if (high) {
            z += 46 * MapRules.octave(seed, group, MapHash.PURPOSE_SHEAR,
                    x, z * .375, 216, width, height * .375);
        }
        x *= sx;
        z *= sz;
        width *= sx;
        height *= sz;
        double broad = MapRules.octave(seed, group, MapHash.PURPOSE_NOISE_COARSE,
                x, z, 384, width, height);
        double curls = MapRules.octave(seed, group, MapHash.PURPOSE_NOISE_FINE,
                x + 33 * broad, z - 57 * broad, high ? 176 : mid ? 146 : 108, width, height);
        return MapRules.rank(.65 * broad + .35 * curls);
    }

    static void shape(MapRules.Sample s, int group, double threshold) {
        // The core builds vertically from a much flatter condensation base.
        // The outermost voxels are thin so no rectangular end cap spans a bank.
        double core = Math.sqrt(Math.clamp(1 - threshold / s.cover, 0, 1));
        double span = s.topY - s.baseY;
        double depth;
        if (group == CloudSource.GROUP_HIGH) {
            s.baseY += 8 * core;
            depth = 4 + 10 * core;
        } else if (group == CloudSource.GROUP_MID) {
            s.baseY += 5 * (1 - core);
            depth = 5 + Math.clamp(.46 * span, 17, 33) * core;
        } else {
            s.baseY += 8 * (1 - core);
            depth = 6 + Math.clamp(1.2 * span, 46, 85) * core;
        }
        s.topY = s.baseY + depth;
        if (group == CloudSource.GROUP_LOW && s.cover < 1) {
            // Open banks ease from the linear underside toward 8 * (1 - core^3).
            // Keep the same centre, eight-block rim and top so thin edges still join.
            s.baseY += 8 * core * (1 - core * core) * (1 - s.cover * s.cover);
        }
    }
}
