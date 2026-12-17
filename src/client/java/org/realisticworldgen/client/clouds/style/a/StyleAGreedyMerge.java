package org.realisticworldgen.client.clouds.style.a;

import java.util.Arrays;
import java.util.HashMap;

/**
 * The 2D greedy merge of style A's flat faces (CLOUD-RENDERER.md 2.2, task CR11): tops, deck bottoms and anvil undersides
 * that lie in one plane, at one level of detail, merge into rectangles of equal colour.
 *
 * <p>A plane holds one colour per cell, keyed by the cell's column index {@code (i, k)} at the plane's cell size. The merge
 * walks the cells in order of {@code k} then {@code i}; from each unused cell it widens the rectangle along {@code i} while
 * the colour matches, then grows it along {@code k} while every cell of the next row matches, and takes it out of the
 * plane. Every cell lands in exactly one rectangle, and each rectangle holds only cells of its own colour, so the covered
 * area is kept exactly. It is greedy, not optimal: the rectangle count is a bound, not a minimum.
 *
 * <p>Pure: it imports only {@code java.*}.
 */
final class StyleAGreedyMerge {
    /** Offset that keeps packed indices non-negative; column indices stay far inside ±2^31. */
    private static final long OFFSET = 1L << 31;

    private StyleAGreedyMerge() {}

    /** One plane: the colour of each cell, keyed by its packed {@code (i, k)}. */
    static final class Plane {
        final HashMap<Long, Integer> cells = new HashMap<>();

        /**
         * Puts a cell's colour. Returns false when the cell already held a colour; the earlier colour is kept, so the
         * caller can count the coincidence.
         */
        boolean put(long i, long k, int rgb) {
            return cells.putIfAbsent(pack(i, k), rgb) == null;
        }

        int size() {
            return cells.size();
        }
    }

    /** Receives one merged rectangle: cells {@code [i0, i0 + w) × [k0, k0 + h)} of colour {@code rgb}. */
    interface RectSink {
        void rect(long i0, long k0, int w, int h, int rgb);
    }

    /** Packs a cell into one long. The order of the packed keys is by {@code k} first, then {@code i}. */
    static long pack(long i, long k) {
        return ((k + OFFSET) << 32) | (i + OFFSET);
    }

    static long unpackI(long key) {
        return (key & 0xFFFF_FFFFL) - OFFSET;
    }

    static long unpackK(long key) {
        return (key >>> 32) - OFFSET;
    }

    /**
     * Merges one plane into rectangles and removes its cells. Each rectangle is reported once, in the order of its first
     * cell. Returns the number of rectangles.
     */
    static int merge(Plane plane, RectSink sink) {
        long[] keys = new long[plane.cells.size()];
        int n = 0;
        for (Long key : plane.cells.keySet()) {
            keys[n++] = key;
        }
        Arrays.sort(keys);
        int rects = 0;
        for (long key : keys) {
            Integer colourObj = plane.cells.get(key);
            if (colourObj == null) {
                continue;
            }
            int colour = colourObj;
            long i = unpackI(key), k = unpackK(key);
            int w = 1;
            while (matches(plane, i + w, k, colour)) {
                w++;
            }
            int h = 1;
            while (rowMatches(plane, i, k + h, w, colour)) {
                h++;
            }
            for (int dk = 0; dk < h; dk++) {
                for (int di = 0; di < w; di++) {
                    plane.cells.remove(pack(i + di, k + dk));
                }
            }
            sink.rect(i, k, w, h, colour);
            rects++;
        }
        return rects;
    }

    private static boolean matches(Plane plane, long i, long k, int colour) {
        Integer c = plane.cells.get(pack(i, k));
        return c != null && c == colour;
    }

    private static boolean rowMatches(Plane plane, long i0, long k, int w, int colour) {
        for (int di = 0; di < w; di++) {
            if (!matches(plane, i0 + di, k, colour)) {
                return false;
            }
        }
        return true;
    }
}
