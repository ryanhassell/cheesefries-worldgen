package org.realisticworldgen.client.clouds.source;

import org.realisticworldgen.client.clouds.CumulusField;

/**
 * The cumulus birth chance {@code P(cover)} that {@link AtmosphereCloudSource} slews in (P2-5), and its inverse. It is the
 * chance of a reference {@link CumulusField}, copied once into a table of its {@link CumulusField#COVER_NODES} + 1 nodes (the
 * field is linear between them, so the table is exact): the table depends on the field's seed only through its cluster
 * noise, whose statistics are the same for every seed, so one reference stands for all. Built on first use. Pure and
 * lock-free after that.
 */
public final class CumulusDrive {
    /** The seed of the reference field. */
    public static final long REFERENCE_SEED = 847;

    private CumulusDrive() {}

    private static final class Holder {
        static final double[] TABLE = build();

        private static double[] build() {
            CumulusField field = new CumulusField(REFERENCE_SEED);
            double[] t = new double[CumulusField.COVER_NODES + 1];
            for (int k = 0; k < t.length; k++) {
                t[k] = field.birthChance(k / (double) CumulusField.COVER_NODES);
                if (k > 0 && t[k] < t[k - 1]) {
                    t[k] = t[k - 1];
                }
            }
            return t;
        }
    }

    /** The birth chance at a cover 0 to 1 (nondecreasing); NaN reads as 0. */
    public static double chance(double cover) {
        double[] t = Holder.TABLE;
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
        double[] t = Holder.TABLE;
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
