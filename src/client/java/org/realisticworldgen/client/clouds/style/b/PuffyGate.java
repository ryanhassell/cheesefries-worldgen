package org.realisticworldgen.client.clouds.style.b;

import org.realisticworldgen.client.clouds.CumulusInstance;
import org.realisticworldgen.client.clouds.map.CumulusShapes;

/**
 * Style B's cumulus from a kept shape (CLOUD-MAP.md 2.5, CM-4): B's puffy surface is evaluated inside the columns of the
 * cumulus' {@link CumulusShapes.Shape}. Where a column is off, or above its kept height, the point is outside the cloud;
 * everywhere else the puffy surface decides, so in a steady state (the shape caught up with the field) the gate cuts nothing,
 * and while the shape lags only the columns that differ show it. Shape columns are 24 blocks (level 1) so B's voxels (2 to 16
 * blocks) are cut on a grid they all divide.
 */
final class PuffyGate extends PuffyShapes.Shape {
    /** The level the shapes of style B are kept at: 24-block columns, 8-block layers. */
    static final int LEVEL = 1;

    private final PuffyShapes.Shape inner;
    private final int[] units;
    private final int i0, k0, ni, nk;
    private final double cell = CumulusShapes.cellSize(LEVEL);

    PuffyGate(PuffyShapes.Shape inner, CumulusShapes.Shape kept) {
        this.inner = inner;
        this.units = kept.unitsCopy();
        this.i0 = kept.i0();
        this.k0 = kept.k0();
        this.ni = kept.ni();
        this.nk = kept.nk();
        this.minX = inner.minX;
        this.maxX = inner.maxX;
        this.minY = inner.minY;
        this.maxY = inner.maxY;
        this.minZ = inner.minZ;
        this.maxZ = inner.maxZ;
        this.kind = inner.kind;
        this.sigma = inner.sigma;
        this.baseY = inner.baseY;
        this.albedo = inner.albedo;
        this.fringeChance = inner.fringeChance;
        this.feature = inner.feature;
        this.life = inner.life;
    }

    @Override
    public double sdf(double x, double y, double z) {
        double d = inner.sdf(x, y, z);
        if (!(d > 0)) {
            return d;
        }
        int a = (int) Math.floor(x / cell) - i0, b = (int) Math.floor(z / cell) - k0;
        int u = a < 0 || a >= ni || b < 0 || b >= nk ? 0 : units[a * nk + b];
        if (u <= 0) {
            return -1;
        }
        double top = baseY + u * (double) CumulusShapes.UNIT;
        return y >= top ? top - y - 1e-6 : d;
    }

    @Override
    public void window(double x0, double x1, double z0, double z1) {
        inner.window(x0, x1, z0, z1);
    }

    @Override
    public void clearWindow() {
        inner.clearWindow();
    }

    /**
     * What the field says this cumulus is on style B's columns: for each 24-block column, the highest point of the puffy
     * surface found by scanning down from its top at nine sample points, rounded up one layer so the gate never bites a
     * steady surface. Null when no column has cloud.
     */
    static CumulusShapes.Target targetOf(PuffyShapes.Shape puffy, CumulusInstance cloud) {
        double cell = CumulusShapes.cellSize(LEVEL), layer = CumulusShapes.layerSize(LEVEL);
        int per = (int) Math.round(layer / CumulusShapes.UNIT);
        int i0 = (int) Math.floor(puffy.minX / cell), i1 = (int) Math.floor(puffy.maxX / cell);
        int k0 = (int) Math.floor(puffy.minZ / cell), k1 = (int) Math.floor(puffy.maxZ / cell);
        int ni = i1 - i0 + 1, nk = k1 - k0 + 1;
        if (ni <= 0 || nk <= 0 || (long) ni * nk > 4096) {
            return null;
        }
        int[] u = new int[ni * nk];
        boolean any = false;
        double[] off = {-10, 0, 10};
        for (int a = 0; a < ni; a++) {
            for (int b = 0; b < nk; b++) {
                double cx = (i0 + a + 0.5) * cell, cz = (k0 + b + 0.5) * cell;
                double top = Double.NEGATIVE_INFINITY;
                for (int s = 0; s < 9; s++) {
                    double px = cx + off[s % 3], pz = cz + off[s / 3];
                    for (double y = puffy.maxY; y > Math.max(top, puffy.baseY); y -= 6) {
                        if (puffy.sdf(px, y, pz) > 0) {
                            top = y;
                            break;
                        }
                    }
                }
                if (top > puffy.baseY) {
                    int layers = (int) Math.ceil((top - puffy.baseY) / layer) + 1;
                    u[a * nk + b] = Math.min(255 / per, layers) * per;
                    any = true;
                }
            }
        }
        return any ? new CumulusShapes.Target(LEVEL, i0, k0, ni, nk, u, puffy.baseY, cloud.x(), cloud.z(), cloud.radius())
                : null;
    }
}
