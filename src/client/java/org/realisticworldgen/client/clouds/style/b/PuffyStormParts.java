package org.realisticworldgen.client.clouds.style.b;

import org.realisticworldgen.client.clouds.StormVolume;

import java.util.ArrayList;
import java.util.List;

/**
 * A storm, for the voxeliser, as two boxes instead of one (task CR15): the tower (skirt, trunk, turrets, billows and dome,
 * the full height) and the anvil (its ellipse and mammatus, only the anvil's height). The voxeliser allocates every voxel of
 * every 64-block tile a shape's box reaches, up the box's whole height; a storm's box is set by its anvil, kilometres wide,
 * and by its tower, hundreds of blocks tall, so one box asks for both at once: S5's storm needs about 3 million 16-block
 * voxels as one box and about 0.2 million as two. That is what lets a storm within about 2.4 km be voxels at all under
 * {@link StyleBTileMesher#MAX_VOXELS}.
 *
 * <p>Both parts evaluate the whole storm's signed distance ({@link Clip#sdf} delegates), so where the boxes overlap they agree
 * exactly, and nothing of the storm lies outside them: every primitive of {@link PuffyShapes.Storm} is bounded, plus a pad
 * for its surface noise ({@code 0.012 r}). Lighting reads the whole storm's material ({@link PuffyPacker}), so the storm
 * albedo steps and the rim rule are those of the storm, not of a part.
 *
 * <p>Pure. A storm with any non-finite bound is returned whole.
 */
public final class PuffyStormParts {
    private PuffyStormParts() {}

    /** One box of a whole shape: the shape's optics and distance, its own bounds. */
    public static final class Clip extends PuffyShapes.Shape {
        /** The shape this box belongs to. */
        public final PuffyShapes.Shape whole;

        Clip(PuffyShapes.Shape whole, double minX, double maxX, double minY, double maxY, double minZ, double maxZ) {
            this.whole = whole;
            this.kind = whole.kind;
            this.sigma = whole.sigma;
            this.baseY = whole.baseY;
            this.albedo = whole.albedo;
            this.fringeChance = whole.fringeChance;
            this.feature = whole.feature;
            this.life = whole.life;
            this.minX = minX;
            this.maxX = maxX;
            this.minY = minY;
            this.maxY = maxY;
            this.minZ = minZ;
            this.maxZ = maxZ;
        }

        @Override
        public double sdf(double x, double y, double z) {
            return whole.sdf(x, y, z);
        }

        @Override
        public void window(double x0, double x1, double z0, double z1) {
            whole.window(x0, x1, z0, z1);
        }

        @Override
        public void clearWindow() {
            whole.clearWindow();
        }
    }

    /** The storm as its tower box and, when it has an anvil, its anvil box. */
    public static List<PuffyShapes.Shape> of(PuffyShapes.Storm s) {
        // The surface noise adds up to 0.012 r to the distance. Balls, capsules and the trunk change their distance by one
        // per block, so they grow by that much; the skirt ellipsoid's distance changes by only skirtH / skirtR per block
        // sideways, so the noise can push it out to (1 + noise / skirtH) of its radius; the anvil ellipse by
        // min / max of its semi-axes.
        double noise = 0.012 * s.r;
        double pad = noise + 4;
        double skirt = s.skirtR * (1 + noise / Math.max(1e-6, s.skirtH)) + 4;
        double[] tower = {s.cx - skirt, s.cx + skirt, s.base - 4, Math.max(s.elY, s.base + s.skirtH + noise),
                s.cz - skirt, s.cz + skirt};
        for (int i = 0; i < s.nodeHw.length; i++) {
            grow(tower, s.nodeCx[i] - s.nodeHw[i], s.nodeCx[i] + s.nodeHw[i], s.base, s.towerTop, s.nodeCz[i] - s.nodeHw[i],
                    s.nodeCz[i] + s.nodeHw[i]);
        }
        for (PuffyShapes.Ball b : s.balls) {
            grow(tower, b.x() - b.r(), b.x() + b.r(), b.y() - b.r(), b.y() + b.r(), b.z() - b.r(), b.z() + b.r());
        }
        for (PuffyShapes.Pillar p : s.turrets) {
            grow(tower, p.x() - p.r(), p.x() + p.r(), p.y0() - p.r(), p.y1() + p.r(), p.z() - p.r(), p.z() + p.r());
        }
        List<PuffyShapes.Shape> out = new ArrayList<>(2);
        if (!finite(tower)) {
            return List.of(s);
        }
        out.add(clip(s, tower[0] - pad, tower[1] + pad, tower[2] - pad, tower[3] + pad, tower[4] - pad, tower[5] + pad));
        if (s.reach > 0) {
            double semiAlong = 0.5 * (StormVolume.ANVIL_DOWNSHEAR + StormVolume.ANVIL_UPWIND) * s.reach;
            double centreAlong = 0.5 * (StormVolume.ANVIL_DOWNSHEAR - StormVolume.ANVIL_UPWIND) * s.reach;
            double semiAcross = StormVolume.ANVIL_HALF_ACROSS * s.reach;
            double stretch = noise * Math.max(semiAlong, semiAcross) / Math.max(1e-6, Math.min(semiAlong, semiAcross));
            double ex = Math.hypot(semiAlong * s.dirX, semiAcross * s.dirZ) + stretch;
            double ez = Math.hypot(semiAlong * s.dirZ, semiAcross * s.dirX) + stretch;
            double ax = s.cx + s.dirX * centreAlong, az = s.cz + s.dirZ * centreAlong;
            double[] anvil = {ax - ex, ax + ex, s.aBase - 0.07 * s.r, s.aFlat + 1, az - ez, az + ez};
            for (PuffyShapes.Ball m : s.mammatus) {
                grow(anvil, m.x() - m.r(), m.x() + m.r(), m.y() - m.r(), m.y() + m.r(), m.z() - m.r(), m.z() + m.r());
            }
            if (!finite(anvil)) {
                return List.of(s);
            }
            out.add(clip(s, anvil[0] - pad, anvil[1] + pad, anvil[2] - pad, anvil[3] + pad, anvil[4] - pad,
                    anvil[5] + pad));
        }
        return out;
    }

    /** A box of the storm, inside the storm's own box (the voxeliser never samples the whole storm outside that). */
    private static Clip clip(PuffyShapes.Storm s, double minX, double maxX, double minY, double maxY, double minZ,
                             double maxZ) {
        return new Clip(s, Math.max(s.minX, minX), Math.min(s.maxX, maxX), Math.max(s.minY, minY), Math.min(s.maxY, maxY),
                Math.max(s.minZ, minZ), Math.min(s.maxZ, maxZ));
    }

    private static void grow(double[] box, double minX, double maxX, double minY, double maxY, double minZ, double maxZ) {
        box[0] = Math.min(box[0], minX);
        box[1] = Math.max(box[1], maxX);
        box[2] = Math.min(box[2], minY);
        box[3] = Math.max(box[3], maxY);
        box[4] = Math.min(box[4], minZ);
        box[5] = Math.max(box[5], maxZ);
    }

    private static boolean finite(double[] box) {
        for (double v : box) {
            if (!Double.isFinite(v)) {
                return false;
            }
        }
        return box[1] >= box[0] && box[3] >= box[2] && box[5] >= box[4];
    }
}
