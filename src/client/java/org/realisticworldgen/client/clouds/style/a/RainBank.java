package org.realisticworldgen.client.clouds.style.a;

import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.map.CloudMap;
import org.realisticworldgen.client.clouds.map.MapLevels;
import org.realisticworldgen.client.clouds.map.MapRules;

/** Round the exposed edges of deep rain banks in the worker's private mesh copy. */
final class RainBank {
    private RainBank() {}

    private static final int MID = CloudSource.GROUP_MID;
    // Ordinary sculpted mid clouds are at most 38 blocks thick before quantization.
    static boolean deep(int word) {
        return MapLevels.isOn(word) && MapLevels.top(word) - MapLevels.base(word) > 12;
    }

    // A tile can change shape when a neighbour fills in. Hash only the read
    // dependencies: the deep mask, fine-layer neighbours and heights at the shared edge for joins.
    // No timestamps, lighting or scud flags can invalidate the neighbour.
    static long border(CloudMap map, int level, int tx, int tz) {
        int n = CloudMap.tileCells(level);
        int pad = padding(level);
        long h = 1;
        for (int j = -pad; j < n + pad; j++) {
            boolean inside = j >= 0 && j < n;
            int width = inside ? 2 * pad : n + 2 * pad;
            for (int k = 0; k < width; k++) {
                int i = k - pad + (inside && k >= pad ? n : 0);
                int w = map.wordAt(MID, level, tx * n + i, tz * n + j);
                boolean adjacent = (j == -1 || j == n) && i >= 0 && i < n
                        || (i == -1 || i == n) && j >= 0 && j < n;
                int value = adjacent && MapLevels.isOn(w) ? 2 + MapLevels.base(w) * 256 + MapLevels.top(w)
                        : deep(w) ? 1 : level == 0 && MapLevels.isOn(w) ? 2 : 0;
                h = (h ^ value) * 0x100000001b3L;
            }
        }
        return h == 0 ? 1 : h;
    }

    private static int padding(int level) {
        return (int) Math.ceil(120 / CloudMap.cellSize(level));
    }

    /** Changes only the private tile copy. Never write back to the map or change its flip schedule. */
    static boolean shape(int[] words, CloudMap map, int level, int tx, int tz) {
        boolean any = false;
        for (int word : words) {
            if (deep(word)) {
                any = true;
                break;
            }
        }
        if (!any) return false;
        int n = CloudMap.tileCells(level);
        int startX = tx * n, startZ = tz * n;
        double cell = CloudMap.cellSize(level);
        int pad = padding(level);
        int side = n + 2 * pad;
        // A chamfer distance in thirds of a cell. Include the adjacent map, so a
        // continuous bank does not acquire a new edge every 768 blocks.
        int[] d = new int[side * side];
        for (int j = -pad; j < n + pad; j++) {
            for (int i = -pad; i < n + pad; i++) {
                int word = i >= 0 && i < n && j >= 0 && j < n ? words[j * n + i]
                        : map.wordAt(MID, level, startX + i, startZ + j);
                int k = (j + pad) * side + i + pad;
                if (deep(word)) d[k] = 3 * pad;
                else if (level == 0 && MapLevels.isOn(word)) d[k] = -1;
            }
        }
        if (level == 0) {
            // Staggered catch-up can expose a single-file island of full-depth
            // rain. Do not mesh these needles until the bank reaches them.
            // Read the unmodified halo so even a run across a tile edge is
            // decided as a unit. A thin neighbour (-1) is also a real join.
            for (int j = 0; j < n; j++) {
                int row = (j + pad) * side + pad;
                for (int i = 0; i < n; i++) {
                    int p = row + i;
                    if (d[p] > 0 && detached(d, p, side)) words[j * n + i] = 0;
                }
            }
            // Detached runs have no cardinal contact with retained columns,
            // so they cannot shorten the distance to a retained bank's edge.
            for (int k = 0; k < d.length; k++) if (d[k] < 0) d[k] = 0;
        }
        sweep(d, side, 1);
        sweep(d, side, -1);

        int step = MapLevels.layerUnits(level);
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                int k = j * n + i;
                int w = words[k];
                if (!deep(w)) continue;
                double inward = (d[(j + pad) * side + i + pad] / 3.0 - .5) * cell;
                if (inward >= 108) continue;
                double lobe = MapRules.theta(map, MID, level, startX + i, startZ + j);
                double t = Math.max(0, 1 - inward / (72 + 36 * lobe));
                int base = MapLevels.base(w), top = MapLevels.top(w);
                // Feather to a thin cap. The same periodic field that placed
                // the bank shifts the roll; its interior keeps full thickness.
                double lost = (top - base - 3) * t * t * (.32 + .68 * t);
                int trim = Math.min((top - base) / step - 1, (int) Math.round(lost / step));
                int lift = (int) Math.round(trim * (.30 + .36 * lobe));
                int lo = base + lift * step, hi = top - (trim - lift) * step;
                // A one-cell spur on a supported bank should grow from a
                // shallow lip, not start at the full height of a rolled edge.
                int p = (j + pad) * side + i + pad;
                if (level == 0 && d[p] == 3 && !backed(d, p, side)) {
                    lo = (base + top) / 2 - 1;
                    hi = lo + 2;
                } else if (level == 0 && d[p] < 6 && !nearCore(d, p, side)) {
                    // A 2x2 patch can straddle a tile seam before the bank fills in.
                    // Bound its depth by its local width (12-block cells, 4-block
                    // layers). A missing diagonal allows one more cell of depth.
                    int limit = d[p] == 3 ? 6 : 9;
                    if (hi - lo > limit) {
                        // Follow the roll but retain the natural join of equal-height cells.
                        int mid = (base + top - 1) / 2;
                        lo = Math.clamp((lo + hi - limit) / 2, mid - limit + 1, mid);
                        hi = lo + limit;
                    }
                }
                // Keep a common layer at every existing join, even across tiles.
                // Always use original heights so traversal order cannot change it.
                for (int dir = 0; dir < 4; dir++) {
                    int x = startX + i + (dir == 0 ? -1 : dir == 1 ? 1 : 0);
                    int z = startZ + j + (dir == 2 ? -1 : dir == 3 ? 1 : 0);
                    int other = map.wordAt(MID, level, x, z);
                    if (!MapLevels.isOn(other)) continue;
                    int a = Math.max(base, MapLevels.base(other));
                    int b = Math.min(top, MapLevels.top(other));
                    if (b - a < step) continue;
                    int join = a + (b - a - step) / (2 * step) * step;
                    lo = Math.min(lo, join);
                    hi = Math.max(hi, join + step);
                }
                words[k] = MapLevels.withHeights(w, lo, hi);
            }
        }
        return true;
    }

    // Reject only detached straight runs of one to four fine cells. No
    // erosion of bends, crossings, narrow bridges or the ends of larger arms.
    private static boolean detached(int[] d, int p, int side) {
        boolean x = d[p - 1] != 0 || d[p + 1] != 0;
        if (x && (d[p - side] != 0 || d[p + side] != 0)) return false;
        int axis = x ? 1 : side, cross = x ? side : 1;
        int length = 1;
        for (int step = -axis; step <= axis; step += 2 * axis) {
            for (int q = p + step; d[q] != 0; q += step) {
                if (++length > 4 || d[q] < 0 || d[q - cross] != 0 || d[q + cross] != 0) return false;
            }
        }
        return true;
    }

    // A chamfer distance of six requires all eight surrounding cells.
    // Keep the original roll anywhere in such a 3x3, including across tiles.
    private static boolean nearCore(int[] d, int p, int side) {
        for (int row = p - side; row <= p + side; row += side) {
            if (d[row - 1] >= 6 || d[row] >= 6 || d[row + 1] >= 6) return true;
        }
        return false;
    }

    private static boolean backed(int[] d, int p, int side) {
        return d[p - 1] > 0 && (d[p - side] > 0 && d[p - side - 1] > 0
                || d[p + side] > 0 && d[p + side - 1] > 0)
                || d[p + 1] > 0 && (d[p - side] > 0 && d[p - side + 1] > 0
                || d[p + side] > 0 && d[p + side + 1] > 0);
    }

    private static void sweep(int[] d, int side, int dir) {
        int stride = dir * side;
        for (int j = 1; j < side - 1; j++) {
            int k = dir > 0 ? j * side + 1 : (side - j) * side - 2;
            for (int i = 1; i < side - 1; i++, k += dir) {
                if (d[k] == 0) continue;
                int axis = Math.min(d[k - dir], d[k - stride]) + 3;
                int diagonal = Math.min(d[k - stride - 1], d[k - stride + 1]) + 4;
                d[k] = Math.min(d[k], Math.min(axis, diagonal));
            }
        }
    }
}
