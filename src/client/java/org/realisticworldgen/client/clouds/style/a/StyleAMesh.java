package org.realisticworldgen.client.clouds.style.a;

import java.util.Arrays;

/**
 * The quads of one style A mesh (CLOUD-RENDERER.md 2.2, task CR11): each quad is flat, axis-aligned, carries its vanilla
 * direction ({@code 0} down, {@code 1} up, {@code 2} north, {@code 3} south, {@code 4} west, {@code 5} east), its baked
 * colour as {@code 0xRRGGBB} and the level of detail of its cells. Corners are in world blocks.
 *
 * <p>Built by {@link StyleAMesher.Scene#mesh}. Immutable once built.
 */
public final class StyleAMesh {
    /** Counts from one mesh build. */
    public static final class Stats {
        /** Envelopes whose bounding box met the requested rectangle. */
        public long envelopes;
        /** Layer cells emitted (the sum of span lengths over owned columns). */
        public long cells;
        /** Exposed faces before any merge: two per span plus one per exposed side layer. */
        public long faces;
        /** Quads after the vertical merge of side runs and the 2D greedy merge of tops and bottoms. */
        public long quads;
        /** Top or bottom faces that landed on a cell already taken by another object at the same height and level. */
        public long coincident;
    }

    private final double[] corners;
    private final int[] rgb;
    private final byte[] direction;
    private final byte[] lod;
    private final int count;
    private final Stats stats;

    private StyleAMesh(double[] corners, int[] rgb, byte[] direction, byte[] lod, int count, Stats stats) {
        this.corners = corners;
        this.rgb = rgb;
        this.direction = direction;
        this.lod = lod;
        this.count = count;
        this.stats = stats;
    }

    /** Number of quads. */
    public int count() {
        return count;
    }

    /** The vanilla direction of quad {@code q}, 0 to 5. */
    public int direction(int q) {
        return direction[q];
    }

    /** The baked colour of quad {@code q} as {@code 0xRRGGBB}. */
    public int rgb(int q) {
        return rgb[q];
    }

    /** The level of detail of quad {@code q}'s cells. */
    public int lod(int q) {
        return lod[q];
    }

    /** Coordinate {@code axis} (0 x, 1 y, 2 z) of corner {@code c} (0 to 3) of quad {@code q}, in blocks. */
    public double corner(int q, int c, int axis) {
        return corners[q * 12 + c * 3 + axis];
    }

    /** Area of quad {@code q} in square blocks: the product of its two edge lengths (the quads are rectangles). */
    public double area(int q) {
        // Corners run a, b, c, d around the quad; a to b and b to c are its two axis-aligned edges.
        double e1 = Math.abs(corner(q, 1, 0) - corner(q, 0, 0)) + Math.abs(corner(q, 1, 1) - corner(q, 0, 1))
                + Math.abs(corner(q, 1, 2) - corner(q, 0, 2));
        double e2 = Math.abs(corner(q, 2, 0) - corner(q, 1, 0)) + Math.abs(corner(q, 2, 1) - corner(q, 1, 1))
                + Math.abs(corner(q, 2, 2) - corner(q, 1, 2));
        return e1 * e2;
    }

    /** The counts of the build that made this mesh. */
    public Stats stats() {
        return stats;
    }

    /** Accumulates quads. Not thread-safe: one builder per build. */
    static final class Builder {
        private double[] corners = new double[12 * 256];
        private int[] rgb = new int[256];
        private byte[] direction = new byte[256];
        private byte[] lod = new byte[256];
        private int count;

        void quad(int dir, int colour, int level, double ax, double ay, double az, double bx, double by, double bz,
                  double cx, double cy, double cz, double dx, double dy, double dz) {
            if (count == rgb.length) {
                int n = rgb.length * 2;
                corners = Arrays.copyOf(corners, n * 12);
                rgb = Arrays.copyOf(rgb, n);
                direction = Arrays.copyOf(direction, n);
                lod = Arrays.copyOf(lod, n);
            }
            int o = count * 12;
            corners[o] = ax;
            corners[o + 1] = ay;
            corners[o + 2] = az;
            corners[o + 3] = bx;
            corners[o + 4] = by;
            corners[o + 5] = bz;
            corners[o + 6] = cx;
            corners[o + 7] = cy;
            corners[o + 8] = cz;
            corners[o + 9] = dx;
            corners[o + 10] = dy;
            corners[o + 11] = dz;
            rgb[count] = colour;
            direction[count] = (byte) dir;
            lod[count] = (byte) level;
            count++;
        }

        int count() {
            return count;
        }

        StyleAMesh build(Stats stats) {
            return new StyleAMesh(Arrays.copyOf(corners, count * 12), Arrays.copyOf(rgb, count),
                    Arrays.copyOf(direction, count), Arrays.copyOf(lod, count), count, stats);
        }
    }

    /** An empty mesh with no quads. */
    static StyleAMesh empty(Stats stats) {
        return new StyleAMesh(new double[0], new int[0], new byte[0], new byte[0], 0, stats);
    }
}
