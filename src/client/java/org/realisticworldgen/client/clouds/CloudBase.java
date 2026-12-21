package org.realisticworldgen.client.clouds;

/** Shallow condensation bowls in the same moving space as the turrets.
 * A small inner slope levels out rapidly. The rim lifts without a cut through
 * every puff at one Y. The bounds fit the mesher's eight blocks of headroom. */
public final class CloudBase {
    private CloudBase() {}

    public static double rise(double dx, double dz, double radius) {
        double r = Math.max(1, radius);
        double x = dx / r, z = dz / r;
        double bank = Math.min(1, x * x + z * z + .24 * x * z);
        return Math.min(8, .125 * r) * bank * (1.6 - .6 * bank);
    }

    public static int layers(double dx, double dz, double radius, double layer) {
        return Math.min((int) (8 / layer), (int) Math.round(rise(dx, dz, radius) / layer));
    }
}
