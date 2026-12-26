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
    // dependencies: the deep mask, and heights at the shared edge for joins.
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
                        : deep(w) ? 1 : 0;
                h = (h ^ value) * 0x100000001b3L;
            }
        }
        return h == 0 ? 1 : h;
    }

    private static int padding(int level) {
        return (int) Math.ceil(120 / CloudMap.cellSize(level));
    }

    /** Changes only the private tile copy. Retain the on/off mask and the scud and age bits. */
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
                if (deep(word)) d[(j + pad) * side + i + pad] = 3 * pad;
            }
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
