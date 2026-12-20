package org.realisticworldgen.client.clouds;

import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;

/**
 * The heightmap snapshot behind the cloud scene's {@code groundY} (CLOUD-RENDERER.md 1.1 and 1.6, task CR10): the highest
 * free Y of every loaded chunk in a square window around the camera, frozen at one moment, so the cloud worker can read
 * the ground without touching the level.
 *
 * <p>A snapshot is immutable. {@link #groundY} answers a world point with its chunk's highest free Y (the first air block
 * above the topmost motion-blocking, non-leaf block, as {@link LevelChunkHeights} reads it), or NaN when that chunk is
 * outside the window or was not loaded. NaN is the "use your own default" value of {@link CloudSource#layers}.
 *
 * <p>Snapshots are made by a {@link Cache} on the render thread, which reads at most {@link Cache#CHUNKS_PER_CAPTURE}
 * chunks per capture. Unknown chunks get nearest-first priority. A rotating pass also covers the entire window,
 * including edits and unloaded chunks that may have become available.
 *
 * <p>Pure: no Minecraft types. The level is read through {@link ChunkHeights}, which the client implements over its
 * {@code ClientLevel} ({@code LevelChunkHeights}). Out-of-range inputs are clamped and counted, never thrown on.
 */
public final class GroundSnapshot {
    /** Largest window radius in chunks (a 65 by 65 chunk window, vanilla's largest render distance). */
    public static final int MAX_RADIUS_CHUNKS = 32;

    /** The snapshot with no ground known: every query is NaN. */
    public static final GroundSnapshot EMPTY = new GroundSnapshot(0, 0, 0, new float[0], 0);

    /** Reads one chunk on the render thread. */
    @FunctionalInterface
    public interface ChunkHeights {
        /** The value of an unloaded or unreadable chunk. */
        int MISSING = Integer.MIN_VALUE;

        /** The highest free Y of the chunk at (chunkX, chunkZ), or {@link #MISSING}. Must never load or generate a chunk. */
        int highestFreeY(int chunkX, int chunkZ);
    }

    private final int minChunkX;
    private final int minChunkZ;
    private final int side;
    /** Highest free Y per chunk, row-major by z then x; NaN where unknown. */
    private final float[] heights;
    private final int known;

    private GroundSnapshot(int minChunkX, int minChunkZ, int side, float[] heights, int known) {
        this.minChunkX = minChunkX;
        this.minChunkZ = minChunkZ;
        this.side = side;
        this.heights = heights;
        this.known = known;
    }

    /** The ground under a world point: its chunk's highest free Y, or NaN when unknown. A NaN coordinate gives NaN. */
    public double groundY(double x, double z) {
        if (side == 0 || !(Double.isFinite(x) && Double.isFinite(z))) {
            return Double.NaN;
        }
        long cx = Math.floorDiv((long) Math.floor(x), 16L) - minChunkX;
        long cz = Math.floorDiv((long) Math.floor(z), 16L) - minChunkZ;
        if (cx < 0 || cz < 0 || cx >= side || cz >= side) {
            return Double.NaN;
        }
        return heights[(int) cz * side + (int) cx];
    }

    /** Chunks with a known height. */
    public int knownChunks() {
        return known;
    }

    /** Window side in chunks (0 for {@link #EMPTY}). */
    public int side() {
        return side;
    }

    /** Chunk X of the window's west edge. */
    public int minChunkX() {
        return minChunkX;
    }

    /** Chunk Z of the window's north edge. */
    public int minChunkZ() {
        return minChunkZ;
    }

    /**
     * Makes snapshots, keeping what it has read between captures. Render thread only: it is the one place in the cloud
     * renderer that reads the level for heights.
     */
    public static final class Cache {
        /** Chunks read per capture at most. One chunk scans 256 heightmap columns. */
        public static final int CHUNKS_PER_CAPTURE = 256;

        private final int budget;
        /** Chunk key to height (NaN for a chunk read as missing). Pruned to the window at each capture. */
        private final Map<Long, Float> heights = new HashMap<>();
        private int[] order = new int[0];
        private final BitSet sampled = new BitSet();
        private int orderRadius = -1;
        private int refreshCursor;
        private long reads;
        private long clamped;

        public Cache() {
            this(CHUNKS_PER_CAPTURE);
        }

        /** A cache that reads at most {@code budget} chunks per capture (at least 1). */
        public Cache(int budget) {
            this.budget = Math.max(1, budget);
        }

        /**
         * Captures the window of {@code radiusChunks} around the camera's chunk. Reads unknown (never read, or read as
         * missing) chunks nearest first, then sweeps all positions round-robin, at most {@code budget} reads in all. A radius
         * outside 0 to {@link #MAX_RADIUS_CHUNKS}, or a non-finite camera, is clamped and counted. A lookup that throws
         * counts as a missing chunk.
         */
        public GroundSnapshot capture(ChunkHeights lookup, double camX, double camZ, int radiusChunks) {
            if (lookup == null) {
                clamped++;
                return EMPTY;
            }
            int radius = radiusChunks;
            if (radius < 0 || radius > MAX_RADIUS_CHUNKS) {
                clamped++;
                radius = Math.max(0, Math.min(MAX_RADIUS_CHUNKS, radius));
            }
            double x = camX;
            double z = camZ;
            if (!(Double.isFinite(x) && Double.isFinite(z))) {
                clamped++;
                x = Double.isFinite(x) ? x : 0;
                z = Double.isFinite(z) ? z : 0;
            }
            int centreX = (int) Math.max(Integer.MIN_VALUE / 2, Math.min(Integer.MAX_VALUE / 2, Math.floorDiv((long) Math.floor(x), 16L)));
            int centreZ = (int) Math.max(Integer.MIN_VALUE / 2, Math.min(Integer.MAX_VALUE / 2, Math.floorDiv((long) Math.floor(z), 16L)));
            int side = 2 * radius + 1;
            int minX = centreX - radius;
            int minZ = centreZ - radius;
            prepareOrder(radius);

            // Forget chunks that left the window.
            heights.keySet().removeIf(key -> {
                int kx = (int) (key >> 32);
                int kz = (int) (long) key;
                return kx < minX || kz < minZ || kx >= minX + side || kz >= minZ + side;
            });

            // Nearby misses can consume the priority pass every frame. Reserve at least one rotating read.
            sampled.clear();
            int unknownBudget = budget - Math.max(1, budget / 4);
            int left = budget;
            for (int i = 0; i < order.length && unknownBudget > 0; i++) {
                int cx = minX + order[i] % side;
                int cz = minZ + order[i] / side;
                Float h = heights.get(key(cx, cz));
                if (h == null || h.isNaN()) {
                    heights.put(key(cx, cz), read(lookup, cx, cz));
                    sampled.set(i);
                    unknownBudget--;
                    left--;
                }
            }
            // Advance even over priority reads. A stable window gets a full sweep within ceil(area / reserve)
            // captures, including far chunks that the priority pass has never reached.
            for (int n = 0; n < order.length && left > 0; n++) {
                int i = refreshCursor;
                refreshCursor = (refreshCursor + 1) % order.length;
                if (sampled.get(i)) continue;
                int cx = minX + order[i] % side;
                int cz = minZ + order[i] / side;
                heights.put(key(cx, cz), read(lookup, cx, cz));
                left--;
            }

            float[] grid = new float[side * side];
            Arrays.fill(grid, Float.NaN);
            int known = 0;
            for (int cz = 0; cz < side; cz++) {
                for (int cx = 0; cx < side; cx++) {
                    Float h = heights.get(key(minX + cx, minZ + cz));
                    if (h != null && !h.isNaN()) {
                        grid[cz * side + cx] = h;
                        known++;
                    }
                }
            }
            return new GroundSnapshot(minX, minZ, side, grid, known);
        }

        /** Chunk reads since construction. */
        public long reads() {
            return reads;
        }

        /** Inputs clamped since construction. */
        public long clamped() {
            return clamped;
        }

        /** Forgets every height (level change). */
        public void clear() {
            heights.clear();
            refreshCursor = 0;
        }

        private float read(ChunkHeights lookup, int cx, int cz) {
            reads++;
            int y;
            try {
                y = lookup.highestFreeY(cx, cz);
            } catch (RuntimeException e) {
                clamped++;
                return Float.NaN;
            }
            return y == ChunkHeights.MISSING ? Float.NaN : (float) y;
        }

        /** The window's cell indices sorted by distance from the centre chunk (ties row-major), cached per radius. */
        private void prepareOrder(int radius) {
            if (radius == orderRadius) {
                return;
            }
            int side = 2 * radius + 1;
            Integer[] cells = new Integer[side * side];
            for (int i = 0; i < cells.length; i++) {
                cells[i] = i;
            }
            Arrays.sort(cells, (a, b) -> {
                int ax = a % side - radius, az = a / side - radius;
                int bx = b % side - radius, bz = b / side - radius;
                int c = Integer.compare(ax * ax + az * az, bx * bx + bz * bz);
                return c != 0 ? c : Integer.compare(a, b);
            });
            order = new int[cells.length];
            for (int i = 0; i < cells.length; i++) {
                order[i] = cells[i];
            }
            orderRadius = radius;
            refreshCursor = 0;
        }

        private static long key(int cx, int cz) {
            return ((long) cx << 32) | (cz & 0xFFFF_FFFFL);
        }
    }
}
