package org.realisticworldgen.client.clouds.style.c;

import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.LayerStack;

import static org.realisticworldgen.client.clouds.style.c.SoftFieldPack.*;

/** Live fair-weather relief on the existing filtered deck pages. No new work in the ray or shadow march. */
final class SoftDeckShape {
    private static final int STRIDE = 4, SIDE = HALF_TEXELS / STRIDE + 2;
    private final byte[] wet = new byte[SIDE * SIDE];
    private final CloudSource source;
    private final double cx, cz;
    private final long ox, oz, seed;

    SoftDeckShape(CloudSource source, double originX, double originZ, double cx, double cz) {
        this.source = source;
        this.cx = cx;
        this.cz = cz;
        ox = Math.round(originX / BLOCKS_PER_TEXEL);
        oz = Math.round(originZ / BLOCKS_PER_TEXEL);
        seed = source.geometrySeed();
    }

    void apply(int tx, int tz, double wx, double wz, LayerStack s) {
        if (s.nimbostratus || s.lowType == LayerStack.FOG
                || s.midCover > 0 && s.lowCover > 0 && s.midBaseY <= s.lowTopY) return;
        boolean low = (s.lowType == LayerStack.STRATOCUMULUS || s.lowType == LayerStack.STRATUS)
                && broken(s.lowCover) && s.lowTopY > s.lowBaseY;
        boolean mid = broken(s.midCover) && s.midTopY > s.midBaseY;
        if (!(low || mid) || !dry(tx, tz, wx, wz)) return;
        // Both pages follow the frozen capture lattice, including across recentering and multi-frame captures.
        double x = ox + tx + .5, z = oz + tz + .5;
        if (low) {
            double h = crown(x / 7.5, z / 6, seed ^ StyleCScene.DECK_SEED_LOW);
            double amount = relief(s.lowCover);
            double depth = s.lowTopY - s.lowBaseY;
            double lift = Math.min(32, .8 * depth);
            if (s.midCover > 0) lift = Math.min(lift, Math.max(0, s.midBaseY - s.lowTopY - 8));
            s.lowTopY += (float) (amount * (h * lift - (1 - h) * .72 * depth));
            s.lowCover = cover(s.lowCover, amount, h);
        }
        if (mid) {
            double h = crown((x + .35 * z) / 4.5, (z - .35 * x) / 3.75, seed ^ StyleCScene.DECK_SEED_MID);
            double amount = relief(s.midCover);
            s.midTopY -= (float) (amount * (1 - .94 * h) * .8 * (s.midTopY - s.midBaseY));
            s.midCover = cover(s.midCover, amount, h);
        }
    }

    private static boolean broken(float cover) {
        return cover > 0 && cover < .9f;
    }

    private static double relief(float cover) {
        double t = Math.min(1, (.9 - cover) * 4);
        return t * t * (3 - 2 * t);
    }

    private static float cover(float cover, double amount, double h) {
        double t = Math.min(1, h * 2);
        double centre = Math.min(1, 1.45 * cover) * t * t * (3 - 2 * t);
        return (float) (cover + amount * (centre - cover));
    }

    // Overlapping half ellipsoids. Jitter + maximum radius stays below one cell so four corners suffice.
    private static double crown(double x, double z, long seed) {
        long i = (long) Math.floor(x), j = (long) Math.floor(z);
        double best = 0;
        for (int dz = 0; dz <= 1; dz++) {
            for (int dx = 0; dx <= 1; dx++) {
                long hash = SoftNoise64.mix(seed, i + dx, j + dz);
                double u = x - i - dx + ((hash & 255) - 127.5) * .0025;
                double v = z - j - dz + (((hash >>> 8) & 255) - 127.5) * .0025;
                double r = .40 + ((hash >>> 16) & 255) * .001;
                double q = 1 - (u * u + v * v) / (r * r);
                best = Math.max(best, q * (.55 + ((hash >>> 24) & 255) * .00175));
            }
        }
        return Math.sqrt(best);
    }

    // Exact at the viewer. In the distance guard the four surrounding 256-block weather probes.
    // Cache only for this sliced capture. Storm volumes and shafts always use the original cell list.
    private boolean dry(int tx, int tz, double x, double z) {
        if (Math.max(Math.abs(x - cx), Math.abs(z - cz)) <= 384) return source.rainIntensity(x, z) == 0;
        int a = tx + Math.floorMod(ox, STRIDE), b = tz + Math.floorMod(oz, STRIDE);
        for (int j = b / STRIDE; j <= b / STRIDE + 1; j++) {
            for (int i = a / STRIDE; i <= a / STRIDE + 1; i++) {
                int k = j * SIDE + i;
                if (wet[k] == 0) {
                    float rain = source.rainIntensity(x + (i * STRIDE - a) * BLOCKS_PER_TEXEL,
                            z + (j * STRIDE - b) * BLOCKS_PER_TEXEL);
                    wet[k] = (byte) (rain == 0 ? 1 : 2);
                }
                if (wet[k] == 2) return false;
            }
        }
        return true;
    }
}
