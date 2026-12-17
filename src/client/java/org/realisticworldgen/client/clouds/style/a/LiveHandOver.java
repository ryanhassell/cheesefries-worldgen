package org.realisticworldgen.client.clouds.style.a;

import org.realisticworldgen.client.clouds.PackedFace;
import org.realisticworldgen.client.clouds.gpu.CloudMeshHash;
import org.realisticworldgen.client.clouds.gpu.PackedTile;

import java.util.Arrays;

/**
 * CL-16 (CLOUD-LIVE-B.md CL-B4): a live same-level rebuild is a hand-over, not a whole-tile cross-fade.
 *
 * <p>The incoming mesh is re-packed so that, inside each direction range, its faces come in three groups: the faces the
 * version on screen also has (<em>kept</em>, drawn at full strength at once), the faces only the incoming version has
 * (<em>new</em>, dithered in) and the faces only the outgoing version has (<em>ghosts</em>, copied from it and dithered
 * out). The outgoing mesh is then freed the moment the incoming one draws, so a tile whose rebuild changed 1% of its faces
 * dithers 1% of them instead of every one. Faces are matched by tile-local cell, direction and rim bit after moving the
 * outgoing ones into the incoming tile's frame, which is the same as the world cell the dither hash is taken from (CL-8),
 * so a kept face keeps its hash and the dither never re-rolls it. A face keeps the incoming version's colour; colour
 * alone never makes a face new.
 *
 * <p>Pure: no Minecraft, no GPU.
 */
final class LiveHandOver {
    /** Per mesh: counts per direction of kept faces (ints 0..5) and new faces (ints 6..11); the rest are ghosts. */
    static final int GROUP_INTS = 2 * PackedFace.DIRECTIONS;

    /** The group counts of a body mesh and of a rim mesh. */
    record Groups(int[] body, int[] rim) {}

    /** The re-packed incoming tile, its groups, and how much changed. */
    record Result(PackedTile tile, Groups groups, int kept, int added, int removed, int dropped, long colourSum,
                  int colourMax, int thinMax) {
        /** Faces the hand-over dithers (new and ghosts). */
        int changed() {
            return added + removed;
        }

        /**
         * The mean over the kept faces of the largest colour channel step (0..255) the incoming version's baked colour
         * takes from the outgoing one. A kept face takes the incoming colour at once, so this is the shade pop the old
         * whole-tile cross-fade used to hide.
         */
        double colourMean() {
            return kept == 0 ? 0 : (double) colourSum / kept;
        }
    }

    /**
     * More than this share of the outgoing faces falling outside the incoming tile's cell range means the two versions are
     * not the same stretch of sky (a wrapped or jumped origin): they are never hand-overs, the rebuild cross-fades whole.
     */
    static final double DROPPED_MAX_SHARE = 0.2;

    private LiveHandOver() {}

    /**
     * Diffs {@code now} against {@code old} (the tile on screen, with its groups when it was itself a hand-over, so its own
     * ghosts are never carried on). Returns null when the two cannot be compared (another cell size, or an origin jump so
     * large that more than {@link #DROPPED_MAX_SHARE} of the outgoing faces leave the incoming tile's range: a WRAPPED or
     * CUBE seam), and the caller cross-fades the whole tile instead.
     */
    static Result diff(PackedTile old, Groups oldGroups, PackedTile now) {
        if (old == null || now == null || old.cellX() != now.cellX() || old.cellY() != now.cellY() || old.cellZ() != now.cellZ()
                || !(old.cellX() > 0) || !(old.cellY() > 0) || !(old.cellZ() > 0)) {
            return null;
        }
        int dx = CloudMeshHash.originCell(old.originX(), old.cellX()) - CloudMeshHash.originCell(now.originX(), now.cellX());
        int dy = CloudMeshHash.originCell(old.originY(), old.cellY()) - CloudMeshHash.originCell(now.originY(), now.cellY());
        int dz = CloudMeshHash.originCell(old.originZ(), old.cellZ()) - CloudMeshHash.originCell(now.originZ(), now.cellZ());
        int[] bodyGroups = new int[GROUP_INTS], rimGroups = new int[GROUP_INTS];
        long[] stats = new long[7]; // kept, added, removed, dropped, colour sum, colour max, thin max
        PackedTile.Faces body = merge(old.body(), oldGroups == null ? null : oldGroups.body(), now.body(), dx, dy, dz,
                bodyGroups, stats);
        PackedTile.Faces rim = merge(old.rim(), oldGroups == null ? null : oldGroups.rim(), now.rim(), dx, dy, dz,
                rimGroups, stats);
        long oldFaces = (long) old.body().faces() + old.rim().faces();
        if (stats[3] > DROPPED_MAX_SHARE * oldFaces) {
            return null;
        }
        PackedTile tile = new PackedTile(now.key(), body, rim, now.originX(), now.originY(), now.originZ(),
                now.cellX(), now.cellY(), now.cellZ());
        return new Result(tile, new Groups(bodyGroups, rimGroups), (int) stats[0], (int) stats[1], (int) stats[2],
                (int) stats[3], stats[4], (int) stats[5], (int) stats[6]);
    }

    private static PackedTile.Faces merge(PackedTile.Faces old, int[] oldGroups, PackedTile.Faces now,
                                          int dx, int dy, int dz, int[] groups, long[] stats) {
        int nNow = now.faces(), nOld = old.faces();
        if (nNow == 0 && nOld == 0) {
            return now;
        }
        byte[] ob = old.bytes(), nb = now.bytes();
        int[] os = old.start(), ns = now.start();
        LongMap oldSet = new LongMap(nOld), nowSet = new LongMap(nNow);
        for (int i = 0; i < nNow; i++) {
            nowSet.put(key(word0(nb, i), word1(nb, i)), word1(nb, i));
        }
        // The outgoing faces that are valid (not its own ghosts), in the incoming frame.
        int[] oldEnd = new int[PackedFace.DIRECTIONS];
        for (int d = 0; d < PackedFace.DIRECTIONS; d++) {
            oldEnd[d] = oldGroups == null ? os[d + 1] : os[d] + oldGroups[d] + oldGroups[PackedFace.DIRECTIONS + d];
        }
        int dropped = 0;
        int[] ghostCount = new int[PackedFace.DIRECTIONS];
        for (int d = 0; d < PackedFace.DIRECTIONS; d++) {
            for (int i = os[d]; i < oldEnd[d]; i++) {
                int w0 = moved(word0(ob, i), dx, dy, dz);
                if (w0 == -1) {
                    dropped++;
                    continue;
                }
                long k = key(w0, word1(ob, i));
                oldSet.put(k, word1(ob, i));
                if (!nowSet.has(k)) {
                    ghostCount[d]++;
                }
            }
        }
        int[] kept = new int[PackedFace.DIRECTIONS], added = new int[PackedFace.DIRECTIONS];
        int ghosts = 0;
        for (int d = 0; d < PackedFace.DIRECTIONS; d++) {
            for (int i = ns[d]; i < ns[d + 1]; i++) {
                long k = key(word0(nb, i), word1(nb, i));
                if (oldSet.has(k)) {
                    kept[d]++;
                    int w1Old = oldSet.get(k), w1Now = word1(nb, i);
                    int dc = colourStep(w1Old, w1Now);
                    stats[4] += dc;
                    stats[5] = Math.max(stats[5], dc);
                    stats[6] = Math.max(stats[6], Math.abs(PackedFace.thin(w1Old) - PackedFace.thin(w1Now)));
                } else {
                    added[d]++;
                }
            }
            ghosts += ghostCount[d];
        }
        byte[] out = new byte[(nNow + ghosts) * PackedFace.BYTES];
        int[] start = new int[PackedFace.DIRECTIONS + 1];
        int at = 0;
        int keptTotal = 0, addedTotal = 0;
        for (int d = 0; d < PackedFace.DIRECTIONS; d++) {
            start[d] = at;
            for (int pass = 0; pass < 2; pass++) {
                for (int i = ns[d]; i < ns[d + 1]; i++) {
                    boolean isKept = oldSet.has(key(word0(nb, i), word1(nb, i)));
                    if (isKept == (pass == 0)) {
                        System.arraycopy(nb, i * PackedFace.BYTES, out, at * PackedFace.BYTES, PackedFace.BYTES);
                        at++;
                    }
                }
            }
            for (int i = os[d]; i < oldEnd[d]; i++) {
                int w0 = moved(word0(ob, i), dx, dy, dz);
                if (w0 != -1 && !nowSet.has(key(w0, word1(ob, i)))) {
                    int w1 = word1(ob, i);
                    PackedFace.writeLittleEndian(out, at * PackedFace.BYTES, w0, w1);
                    at++;
                }
            }
            groups[d] = kept[d];
            groups[PackedFace.DIRECTIONS + d] = added[d];
            keptTotal += kept[d];
            addedTotal += added[d];
        }
        start[PackedFace.DIRECTIONS] = at;
        stats[0] += keptTotal;
        stats[1] += addedTotal;
        stats[2] += ghosts;
        stats[3] += dropped;
        return new PackedTile.Faces(out, start);
    }

    /** The largest step of one colour channel between two faces' baked colours, 0..255. */
    private static int colourStep(int w1a, int w1b) {
        int a = PackedFace.rgb(w1a), b = PackedFace.rgb(w1b);
        return Math.max(Math.abs((a >> 16 & 0xFF) - (b >> 16 & 0xFF)),
                Math.max(Math.abs((a >> 8 & 0xFF) - (b >> 8 & 0xFF)), Math.abs((a & 0xFF) - (b & 0xFF))));
    }

    /** The outgoing face's word0 in the incoming tile's frame, or -1 when it falls outside the incoming tile's range. */
    private static int moved(int w0, int dx, int dy, int dz) {
        int x = PackedFace.x(w0) + dx, y = PackedFace.y(w0) + dy, z = PackedFace.z(w0) + dz;
        if (x < 0 || x > PackedFace.MAX_CELL_X || z < 0 || z > PackedFace.MAX_CELL_Z || y < 0 || y > PackedFace.MAX_CELL_Y) {
            return -1;
        }
        return PackedFace.word0(x, y, z);
    }

    /** Cell, direction and rim bit: what makes two faces the same face. */
    private static long key(int w0, int w1) {
        return (w0 & 0xFFFFFFFFL) | ((long) (w1 & 0xF) << 32);
    }

    private static int word0(byte[] b, int face) {
        return le(b, face * PackedFace.BYTES);
    }

    private static int word1(byte[] b, int face) {
        return le(b, face * PackedFace.BYTES + 4);
    }

    private static int le(byte[] b, int o) {
        return (b[o] & 0xFF) | (b[o + 1] & 0xFF) << 8 | (b[o + 2] & 0xFF) << 16 | (b[o + 3] & 0xFF) << 24;
    }

    /** An open-addressing map from non-negative longs to ints. */
    private static final class LongMap {
        private final long[] table;
        private final int[] values;
        private final int mask;

        LongMap(int expected) {
            int size = 16;
            while (size < expected * 2) {
                size <<= 1;
            }
            table = new long[size];
            values = new int[size];
            Arrays.fill(table, -1L);
            mask = size - 1;
        }

        private int slot(long k) {
            long h = k * 0x9E3779B97F4A7C15L;
            return (int) (h >>> 32) & mask;
        }

        void put(long k, int v) {
            int i = slot(k);
            while (table[i] != -1L && table[i] != k) {
                i = (i + 1) & mask;
            }
            table[i] = k;
            values[i] = v;
        }

        boolean has(long k) {
            return find(k) >= 0;
        }

        int get(long k) {
            return values[find(k)];
        }

        private int find(long k) {
            int i = slot(k);
            while (table[i] != -1L) {
                if (table[i] == k) {
                    return i;
                }
                i = (i + 1) & mask;
            }
            return -1;
        }
    }
}
