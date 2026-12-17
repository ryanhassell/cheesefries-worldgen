package org.realisticworldgen.client.clouds.style.a;

import org.realisticworldgen.client.clouds.FaceLightTerms;
import org.realisticworldgen.client.clouds.PackedFace;

/**
 * Turns a style A mesh into the GPU's packed faces (CLOUD-RENDERER.md 2.1 and 2.2, task CR12).
 *
 * <p>A {@link PackedFace} is one face of one cell of a uniform grid: the tile's model matrix scales cell coordinates by
 * the cell size and the layer height, so a face cannot carry a size. The mesher's quads are therefore cut back into the
 * unit cell faces they were merged from: a top or bottom rectangle of {@code w × h} cells gives {@code w·h} faces, a side
 * run of {@code n} layers gives {@code n}. Merges only ever join faces of equal colour, so this is exact: the packed faces
 * cover the same area with the same colours (the greedy merge still saves worker time, not GPU faces; the design's face
 * budget of 2.2 is counted in these unit faces).
 *
 * <p>The grid of one packed object has one level of detail: every quad of another level is skipped and counted
 * ({@link Result#foreignLevel}). Its origin is a corner on the level's grid; a cell index outside the 10-bit X and Z or
 * 12-bit Y range of {@link PackedFace} drops that face and counts it ({@link Result#outOfRange}), and a corner off the
 * grid is rounded and counted ({@link Result#misaligned}). Tests hold all three at zero for real scenes.
 *
 * <p>A band {@code [bandMin, bandMax)} keeps only the faces of cells whose bottom lies in it, so a storm splits exactly at
 * a layer boundary into the part above its drawn base (stretched by E(d)) and the part hanging below it.
 *
 * <p>Pure: {@code java.*} and the cloud classes only.
 */
public final class StyleAPacker {
    private static final double GRID_TOLERANCE = 1e-6;

    private StyleAPacker() {}

    /**
     * A packed object: the faces, sorted into six direction ranges, and the cell-index box they occupy ({@code min}
     * inclusive, {@code max} exclusive), so the renderer can bound the object for culling without decoding faces.
     */
    public record Result(PackedFace.Packed packed, int faces, int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
                         long foreignLevel, long outOfRange, long misaligned) {
        public boolean empty() {
            return faces == 0;
        }
    }

    /** The world (or cloud-space) box of a mesh's quads: min x, y, z then max x, y, z. All NaN for an empty mesh. */
    public static double[] bounds(StyleAMesh mesh) {
        double[] b = {Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN};
        if (mesh == null || mesh.count() == 0) {
            return b;
        }
        for (int a = 0; a < 3; a++) {
            b[a] = Double.POSITIVE_INFINITY;
            b[a + 3] = Double.NEGATIVE_INFINITY;
        }
        for (int q = 0; q < mesh.count(); q++) {
            for (int c = 0; c < 4; c++) {
                for (int a = 0; a < 3; a++) {
                    double v = mesh.corner(q, c, a);
                    b[a] = Math.min(b[a], v);
                    b[a + 3] = Math.max(b[a + 3], v);
                }
            }
        }
        return b;
    }

    /** {@code value} rounded down onto the grid {@code phase + n·size}. */
    public static double gridFloor(double value, double phase, double size) {
        return phase + Math.floor((value - phase) / size + GRID_TOLERANCE) * size;
    }

    /**
     * Packs the quads of level {@code lod} into unit faces on the grid whose cell (0, 0, 0) has its west-north-bottom
     * corner at {@code (originX, originY, originZ)}, keeping only cells whose bottom Y is in {@code [bandMin, bandMax)}.
     */
    public static Result pack(StyleAMesh mesh, int lod, double originX, double originY, double originZ, double bandMin,
                              double bandMax) {
        double cell = StyleAMesher.cellSize(lod), layer = StyleAMesher.layerSize(lod);
        PackedFace.Builder out = new PackedFace.Builder();
        int[] box = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE,
                Integer.MIN_VALUE};
        long foreign = 0, outside = 0;
        long[] misaligned = {0};
        int n = mesh == null ? 0 : mesh.count();
        for (int q = 0; q < n; q++) {
            if (mesh.lod(q) != lod) {
                foreign++;
                continue;
            }
            int dir = mesh.direction(q);
            int rgb = mesh.rgb(q);
            double x0 = Double.POSITIVE_INFINITY, y0 = Double.POSITIVE_INFINITY, z0 = Double.POSITIVE_INFINITY;
            double x1 = Double.NEGATIVE_INFINITY, y1 = Double.NEGATIVE_INFINITY, z1 = Double.NEGATIVE_INFINITY;
            for (int c = 0; c < 4; c++) {
                double x = mesh.corner(q, c, 0), y = mesh.corner(q, c, 1), z = mesh.corner(q, c, 2);
                x0 = Math.min(x0, x);
                x1 = Math.max(x1, x);
                y0 = Math.min(y0, y);
                y1 = Math.max(y1, y);
                z0 = Math.min(z0, z);
                z1 = Math.max(z1, z);
            }
            int i0 = index(x0, originX, cell, misaligned), i1 = index(x1, originX, cell, misaligned);
            int l0 = index(y0, originY, layer, misaligned), l1 = index(y1, originY, layer, misaligned);
            int k0 = index(z0, originZ, cell, misaligned), k1 = index(z1, originZ, cell, misaligned);
            // A face of direction d of cell (i, l, k) lies on: DOWN y = l, UP y = l + 1, NORTH z = k, SOUTH z = k + 1,
            // WEST x = i, EAST x = i + 1 (the corner table of rwg_cloud_mesh.vsh).
            switch (dir) {
                case StyleAMesher.FACE_DOWN, StyleAMesher.FACE_UP -> {
                    int l = dir == StyleAMesher.FACE_UP ? l0 - 1 : l0;
                    for (int i = i0; i < i1; i++) {
                        for (int k = k0; k < k1; k++) {
                            outside += add(out, box, i, l, k, dir, rgb, originY, layer, bandMin, bandMax);
                        }
                    }
                }
                case StyleAMesher.FACE_NORTH, StyleAMesher.FACE_SOUTH -> {
                    int k = dir == StyleAMesher.FACE_SOUTH ? k0 - 1 : k0;
                    for (int i = i0; i < i1; i++) {
                        for (int l = l0; l < l1; l++) {
                            outside += add(out, box, i, l, k, dir, rgb, originY, layer, bandMin, bandMax);
                        }
                    }
                }
                default -> {
                    int i = dir == StyleAMesher.FACE_EAST ? i0 - 1 : i0;
                    for (int k = k0; k < k1; k++) {
                        for (int l = l0; l < l1; l++) {
                            outside += add(out, box, i, l, k, dir, rgb, originY, layer, bandMin, bandMax);
                        }
                    }
                }
            }
        }
        int faces = out.size();
        if (faces == 0) {
            box = new int[6];
        }
        return new Result(out.pack(), faces, box[0], box[1], box[2], box[3], box[4], box[5], foreign, outside,
                misaligned[0]);
    }

    /** Adds one unit face when its cell is in the band and in range. Returns 1 when it had to drop an out-of-range face. */
    private static int add(PackedFace.Builder out, int[] box, int i, int l, int k, int dir, int rgb, double originY,
                           double layer, double bandMin, double bandMax) {
        double bottom = originY + l * layer;
        // A small tolerance: a cell bottom exactly on the band edge belongs to the band above it.
        if (bottom < bandMin - GRID_TOLERANCE * layer || bottom >= bandMax - GRID_TOLERANCE * layer) {
            return 0;
        }
        if (i < 0 || i > PackedFace.MAX_CELL_X || k < 0 || k > PackedFace.MAX_CELL_Z || l < 0 || l > PackedFace.MAX_CELL_Y) {
            return 1;
        }
        out.add(i, l, k, dir, false, FaceLightTerms.thinFromKey(rgb), rgb & PackedFace.MAX_RGB);
        box[0] = Math.min(box[0], i);
        box[1] = Math.min(box[1], l);
        box[2] = Math.min(box[2], k);
        box[3] = Math.max(box[3], i + 1);
        box[4] = Math.max(box[4], l + 1);
        box[5] = Math.max(box[5], k + 1);
        return 0;
    }

    /** The grid index of a coordinate on the grid {@code origin + n·size}; a coordinate off the grid is counted. */
    private static int index(double v, double origin, double size, long[] misaligned) {
        double f = (v - origin) / size;
        double r = Math.rint(f);
        if (Math.abs(f - r) > GRID_TOLERANCE * Math.max(1, Math.abs(r))) {
            misaligned[0]++;
        }
        if (r < Integer.MIN_VALUE / 2.0) {
            return Integer.MIN_VALUE / 2;
        }
        if (r > Integer.MAX_VALUE / 2.0) {
            return Integer.MAX_VALUE / 2;
        }
        return (int) r;
    }
}
