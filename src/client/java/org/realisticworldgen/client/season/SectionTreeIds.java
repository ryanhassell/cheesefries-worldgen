package org.realisticworldgen.client.season;

import org.realisticworldgen.planet.season.TreeId;

import java.lang.ref.WeakReference;
import java.util.Arrays;

/** One mesh worker's copy of the tree walk results for an immutable section snapshot. */
final class SectionTreeIds implements TreeId.Access {
    private WeakReference<Object> owner;
    private int sx, sy, sz;
    private final long[] ids = new long[4096];
    private final int[] logs = new int[4096];
    private final byte[] distances = new byte[4096];
    private final TreeId.TrunkCache trunks = new TreeId.TrunkCache();
    private TreeId.Access blocks;

    long of(Object region, TreeId.Access access, int x, int y, int z) {
        if (owner == null || !owner.refersTo(region) || !inside(x, y, z)) {
            owner = new WeakReference<>(region);
            sx = x >> 4;
            sy = y >> 4;
            sz = z >> 4;
            Arrays.fill(ids, 0);
            Arrays.fill(logs, -1);
            Arrays.fill(distances, (byte) -2);
            trunks.clear();
        }
        int i = slot(x, y, z);
        // A zero hash is valid. Recomputing it is harmless.
        if (ids[i] != 0) return ids[i];
        blocks = access;
        try {
            ids[i] = trunks.of(this, x, y, z);
            return ids[i];
        } finally {
            blocks = null; // the cursor also references the render region and level
        }
    }

    private boolean inside(int x, int y, int z) {
        return x >> 4 == sx && y >> 4 == sy && z >> 4 == sz;
    }

    private static int slot(int x, int y, int z) {
        return (y & 15) << 8 | (z & 15) << 4 | (x & 15);
    }

    @Override public boolean readable(int x, int y, int z) {
        return blocks.readable(x, y, z);
    }

    @Override public int leafDistance(int x, int y, int z) {
        if (!inside(x, y, z)) return blocks.leafDistance(x, y, z);
        int i = slot(x, y, z);
        if (distances[i] == -2) distances[i] = (byte) blocks.leafDistance(x, y, z);
        return distances[i];
    }

    @Override public int log(int x, int y, int z) {
        if (!inside(x, y, z)) return blocks.log(x, y, z);
        int i = slot(x, y, z);
        if (logs[i] < 0) logs[i] = blocks.log(x, y, z);
        return logs[i];
    }
}
