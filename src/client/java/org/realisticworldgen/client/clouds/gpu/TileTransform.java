package org.realisticworldgen.client.clouds.gpu;

import org.joml.Matrix4f;
import org.realisticworldgen.client.clouds.FarStormScale;

import java.util.concurrent.atomic.AtomicLong;

/**
 * The per-object transforms of the packed-face mesh (CLOUD-RENDERER.md 2.1 and 1.5).
 *
 * <p><b>Model matrix.</b> The vertex shader reads a face's cell coordinates and multiplies them by {@code TextureMat}
 * (the tile model matrix) to get camera-relative world blocks. For a tile it is
 * {@code translate(origin + drift - camera) * scale(cellX, cellY * E, cellZ)}; for a storm object the widths also grow by
 * {@code sqrt(E)} about the cell's centre, so {@code x' = cx + (x - cx) sqrt(E)} while {@code y' = baseY + (y - baseY) E}
 * about the base (the tile origin's Y). The origin, drift and camera are subtracted in double before the cast to float,
 * so a tile 30 million blocks from spawn is placed as exactly as one at spawn.
 *
 * <p><b>Direction ranges.</b> Faces are sorted by direction (PackedFace). An object entirely on one side of the camera
 * on an axis can only show the faces that point back at the camera on that axis, so at most three of the six ranges
 * are drawn, often two. The radial far-plane compression keeps every vertex on its eye ray, so it never changes which
 * side a face is seen from.
 *
 * <p>Pure: {@code java.*} and JOML only. Out-of-range inputs are clamped and counted.
 */
public final class TileTransform {
    /** Vanilla Direction 3D values. */
    public static final int DOWN = 0, UP = 1, NORTH = 2, SOUTH = 3, WEST = 4, EAST = 5;
    public static final int ALL_DIRECTIONS = 0b111111;

    private static final AtomicLong CLAMPED = new AtomicLong();

    private TileTransform() {}

    /** The model matrix of a tile (no exaggeration). */
    public static Matrix4f model(double originX, double originY, double originZ, double driftX, double driftZ,
                                 double cameraX, double cameraY, double cameraZ, float cellX, float cellY, float cellZ) {
        return model(originX, originY, originZ, driftX, driftZ, cameraX, cameraY, cameraZ, cellX, cellY, cellZ, 1, 0, 0);
    }

    /**
     * The model matrix with the far-storm display factor {@code e} (clamped to [1, {@link FarStormScale#E_MAX}]),
     * stretching heights about the origin's Y and widths by {@code sqrt(e)} about the pivot, given in cells from the
     * origin ({@code pivotCellX}, {@code pivotCellZ}).
     */
    public static Matrix4f model(double originX, double originY, double originZ, double driftX, double driftZ,
                                 double cameraX, double cameraY, double cameraZ, float cellX, float cellY, float cellZ,
                                 double e, double pivotCellX, double pivotCellZ) {
        double stretch = clampFactor(e);
        return model(originX, originY, originZ, driftX, driftZ, cameraX, cameraY, cameraZ, cellX, cellY, cellZ, stretch,
                Math.sqrt(stretch), pivotCellX, pivotCellZ);
    }

    /**
     * The model matrix with separate vertical and horizontal stretches (CR12): heights grow by {@code vertical} about the
     * origin's Y and widths by {@code horizontal} about the pivot. A storm's tower and anvil use {@code (E, sqrt E)}; the
     * cloud hanging below its drawn base (the rain-core foot and shelf) uses {@code (1, sqrt E)}, so it widens with the
     * storm above it but keeps its true height and never reaches below the ground. Both are clamped to
     * [1, {@link FarStormScale#E_MAX}] and counted.
     */
    public static Matrix4f model(double originX, double originY, double originZ, double driftX, double driftZ,
                                 double cameraX, double cameraY, double cameraZ, float cellX, float cellY, float cellZ,
                                 double vertical, double horizontal, double pivotCellX, double pivotCellZ) {
        double stretch = clampFactor(vertical);
        double widen = clampFactor(horizontal);
        double cx = finiteCell(cellX), cy = finiteCell(cellY), cz = finiteCell(cellZ);
        double px = finite(pivotCellX) * cx, pz = finite(pivotCellZ) * cz;
        double tx = finite(originX) + finite(driftX) - finite(cameraX) + px * (1 - widen);
        double ty = finite(originY) - finite(cameraY);
        double tz = finite(originZ) + finite(driftZ) - finite(cameraZ) + pz * (1 - widen);
        return new Matrix4f()
                .translate((float) tx, (float) ty, (float) tz)
                .scale((float) (cx * widen), (float) (cy * stretch), (float) (cz * widen));
    }

    /**
     * The direction ranges worth drawing for an object whose camera-relative world bounds are given: a bit per vanilla
     * direction. An axis the camera lies within (or on the boundary of) keeps both of its directions.
     */
    public static int visibleDirections(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        if (!(Double.isFinite(minX) && Double.isFinite(minY) && Double.isFinite(minZ)
                && Double.isFinite(maxX) && Double.isFinite(maxY) && Double.isFinite(maxZ))) {
            CLAMPED.incrementAndGet();
            return ALL_DIRECTIONS;
        }
        int mask = 0;
        mask |= axis(minY, maxY, DOWN, UP);
        mask |= axis(minZ, maxZ, NORTH, SOUTH);
        mask |= axis(minX, maxX, WEST, EAST);
        return mask;
    }

    /** {@code low} faces point toward -axis, {@code high} toward +axis. */
    private static int axis(double min, double max, int low, int high) {
        if (min > 0) {
            return 1 << low;     // the object is wholly on the + side: only faces pointing back (-) are visible
        }
        if (max < 0) {
            return 1 << high;
        }
        return 1 << low | 1 << high;
    }

    /**
     * The draws for a direction mask over a face range table ({@code start[d]} to {@code start[d + 1]} is direction
     * {@code d}): adjacent selected ranges merge into one run. Returned as pairs {@code firstFace, count}; empty runs
     * are dropped.
     */
    public static int[] runs(int[] start, int mask) {
        int[] out = new int[12];
        int n = 0;
        int runStart = -1, runEnd = -1;
        for (int d = 0; d < 6; d++) {
            int a = start[d], b = start[d + 1];
            boolean on = (mask >> d & 1) != 0 && b > a;
            if (on && runStart >= 0 && a == runEnd) {
                runEnd = b;
            } else if (on) {
                if (runStart >= 0) {
                    out[n++] = runStart;
                    out[n++] = runEnd - runStart;
                }
                runStart = a;
                runEnd = b;
            }
        }
        if (runStart >= 0) {
            out[n++] = runStart;
            out[n++] = runEnd - runStart;
        }
        return java.util.Arrays.copyOf(out, n);
    }

    private static double clampFactor(double e) {
        if (!(e >= 1)) {
            CLAMPED.incrementAndGet();
            return 1;
        }
        if (e > FarStormScale.E_MAX) {
            CLAMPED.incrementAndGet();
            return FarStormScale.E_MAX;
        }
        return e;
    }

    /** Inputs clamped since the process started. */
    public static long clampedInputs() {
        return CLAMPED.get();
    }

    private static double finite(double v) {
        if (Double.isFinite(v)) {
            return v;
        }
        CLAMPED.incrementAndGet();
        return 0;
    }

    private static double finiteCell(float v) {
        if (Float.isFinite(v) && v > 0) {
            return v;
        }
        CLAMPED.incrementAndGet();
        return 1;
    }
}
