package org.realisticworldgen.client.clouds.source;

import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.atmosphere.AtmosMath;
import org.realisticworldgen.planet.atmosphere.AtmosphereTimeline;
import org.realisticworldgen.planet.atmosphere.FarWindow;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;

/**
 * Reads the far window (13 x 13 columns, one every {@link FarWindow#STRIDE} grid cells) at a block position for the cloud
 * source: bilinear inside the window, clamped to its edge outside, and between the pair's two windows by the
 * {@link AtmosphereTimeline.FarView} alpha, each advected by its own shift. Pure.
 */
public final class FarWindowGather {
    private FarWindowGather() {}

    /** Number of values {@link #gather} writes: low, high, mid, precip, lcl, hMeanY. */
    public static final int VALUES = 6;

    /**
     * Fills {@code out[0..5]} with {@code cloudLow, cloudHigh, cloudMid, precip (mm/tick), lcl, hMeanY} at block (x, z).
     * {@code geometry} is any frame of the pair (cell width, global size, topology). False when no window is held.
     */
    public static boolean gather(AtmosphereTimeline.FarView view, WeatherFrame geometry, double x, double z, double[] out) {
        if (view == null || geometry == null || (view.a() == null && view.b() == null)) {
            return false;
        }
        FarWindow a = view.a() != null ? view.a() : view.b();
        FarWindow b = view.b() != null ? view.b() : a;
        double alpha = AtmosMath.clamp(view.alpha(), 0, 1);
        double[] va = new double[VALUES];
        double[] vb = new double[VALUES];
        one(a, geometry, x - view.shiftAX(), z - view.shiftAZ(), va);
        if (alpha <= 0 || a == b) {
            System.arraycopy(va, 0, out, 0, VALUES);
            return true;
        }
        one(b, geometry, x - view.shiftBX(), z - view.shiftBZ(), vb);
        for (int i = 0; i < VALUES; i++) {
            out[i] = (1 - alpha) * va[i] + alpha * vb[i];
        }
        return true;
    }

    private static void one(FarWindow w, WeatherFrame g, double x, double z, double[] out) {
        double cw = g.cellWidth();
        double half = g.globalCellsX() * cw / 2;
        // Fractional global column and row: cell centres sit on integers.
        double u = (x + half) / cw - 0.5;
        double v = (z + half) / cw - 0.5;
        double du = u - w.centreX(), dv = v - w.centreZ();
        if (g.topology() == PlanetConfig.Topology.WRAPPED) {
            du = wrap(du, g.globalCellsX());
            dv = wrap(dv, g.globalCellsZ());
        }
        double fi = AtmosMath.clamp(du / FarWindow.STRIDE + FarWindow.HALF, 0, FarWindow.SIZE - 1);
        double fj = AtmosMath.clamp(dv / FarWindow.STRIDE + FarWindow.HALF, 0, FarWindow.SIZE - 1);
        int i0 = Math.min((int) Math.floor(fi), FarWindow.SIZE - 2), j0 = Math.min((int) Math.floor(fj), FarWindow.SIZE - 2);
        double tx = fi - i0, tz = fj - j0;
        FarWindow.Field[] fields = {FarWindow.Field.CLOUD_LOW, FarWindow.Field.CLOUD_HIGH, FarWindow.Field.CLOUD_MID,
                FarWindow.Field.PRECIP, FarWindow.Field.LCL, FarWindow.Field.H_MEAN_Y};
        for (int k = 0; k < VALUES; k++) {
            FarWindow.Field f = fields[k];
            double v00 = w.value(j0 * FarWindow.SIZE + i0, f), v10 = w.value(j0 * FarWindow.SIZE + i0 + 1, f);
            double v01 = w.value((j0 + 1) * FarWindow.SIZE + i0, f), v11 = w.value((j0 + 1) * FarWindow.SIZE + i0 + 1, f);
            out[k] = (1 - tz) * ((1 - tx) * v00 + tx * v10) + tz * ((1 - tx) * v01 + tx * v11);
        }
    }

    private static double wrap(double d, int n) {
        double r = d % n;
        if (r > n / 2.0) r -= n;
        if (r < -n / 2.0) r += n;
        return r;
    }
}
