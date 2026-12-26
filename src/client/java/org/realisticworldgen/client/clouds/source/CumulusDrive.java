package org.realisticworldgen.client.clouds.source;

import org.realisticworldgen.client.clouds.CumulusField;

/**
 * The cumulus birth chance {@code P(cover)} that {@link AtmosphereCloudSource} slews in (P2-5), and its inverse. It is the
 * chance of a reference {@link CumulusField}, precomputed at its {@link CumulusField#COVER_NODES} + 1 nodes (the
 * field is linear between them, so the table is exact): the table depends on the field's seed only through its cluster
 * noise, whose statistics are the same for every seed, so one reference stands for all. Pure and lock-free.
 */
public final class CumulusDrive {
    /** The seed of the reference field. */
    public static final long REFERENCE_SEED = 847;

    private CumulusDrive() {}

    // Exact round-trip doubles from the fixed-seed reference. Do not solve the 40,000-point
    // calibration inside the first render-thread sample. AtmosphereCloudSourceTests rebuilds
    // all 65 entries from CumulusField so a calibration change cannot silently leave stale data.
    private static final double[] TABLE = {
            0.0, 0.018071527686061017, 0.03662024175582701, 0.055672121782208706,
            0.07525537988158248, 0.09540073133621263, 0.11614170862003448, 0.13751502754303147,
            0.15956101655092425, 0.1823241229726591, 0.20585351376894323, 0.23029317471127797,
            0.2575744798582491, 0.2872487951731273, 0.31918307711521265, 0.3551259502478388,
            0.3940636769516459, 0.43720704273482625, 0.4863209922700662, 0.5447103443998458,
            0.6153258492190616, 0.6999505290900743, 0.7945173885286749, 0.9128848154182378,
            1.0684672981165022, 1.2662910533094873, 1.5106903542050532, 1.8470232609411141,
            2.2617363001131707, 2.780056974972922, 3.5605214257543594,
            // Covers 31/64 through 64/64 saturate.
            5.0, 5.0, 5.0, 5.0, 5.0, 5.0, 5.0, 5.0, 5.0, 5.0,
            5.0, 5.0, 5.0, 5.0, 5.0, 5.0, 5.0, 5.0, 5.0, 5.0,
            5.0, 5.0, 5.0, 5.0, 5.0, 5.0, 5.0, 5.0, 5.0, 5.0,
            5.0, 5.0, 5.0, 5.0
    };

    /** The birth chance at a cover 0 to 1 (nondecreasing); NaN reads as 0. */
    public static double chance(double cover) {
        double[] t = TABLE;
        double c = Double.isNaN(cover) ? 0 : Math.max(0, Math.min(1, cover));
        double u = c * CumulusField.COVER_NODES;
        int k = (int) Math.floor(u);
        if (k >= CumulusField.COVER_NODES) {
            return t[CumulusField.COVER_NODES];
        }
        double f = u - k;
        return (1 - f) * t[k] + f * t[k + 1];
    }

    /** The smallest cover whose chance is at least {@code p}: 0 for {@code p <= 0}, 1 above the table's top. */
    public static double cover(double p) {
        double[] t = TABLE;
        int n = CumulusField.COVER_NODES;
        if (!(p > t[0])) {
            return 0;
        }
        if (p > t[n]) {
            return 1;
        }
        int lo = 0, hi = n;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (t[mid] < p) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        double span = t[hi] - t[lo];
        double f = span > 0 ? (p - t[lo]) / span : 0;
        return (lo + Math.max(0, Math.min(1, f))) / n;
    }
}
