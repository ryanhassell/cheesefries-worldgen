package org.realisticworldgen.client.clouds.map;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * The cloud map (CLOUD-MAP.md 2.1): per cloud source, per layer group (low, mid, high), a clipmap of four levels with cells
 * of {@code 12 * 2^L} blocks, each level a square window of {@link #N} x {@link #N} cells around the camera in cloud space
 * (world minus the group's drift), addressed toroidally so that recentring copies nothing but the cells that enter.
 *
 * <p>The map is fixed in cloud space: it never moves, nothing carries it. Meshes are built from {@link #copyTile} only;
 * {@link MapRules} moves the cells toward a target field, at cloud edges and at a capped rate.
 *
 * <p><b>Authority.</b> At each point the finest level whose window holds it is authoritative. A coarser level's cells
 * inside a finer window are <em>derived</em> ({@link MapLevels#derive}) and are recomputed by a cascade whenever a child
 * changes. Cells entering a finer window are <em>upsampled</em> from the coarser cell; cells leaving keep their last
 * derived word and become authoritative. Window origins are whole tiles of 768 blocks, so a parent's four children are
 * always all inside a window or all outside.
 *
 * <p><b>Wrapping (2.10).</b> With a wrap side on an axis the lattice is canonical: the cell index is
 * {@code k * W + j} with {@code j = floor(mod(c, side) / cell)} (the last column of a period may be narrower than a cell),
 * so a coordinate that jumps by one side finds the same cells. When one period fits the window ({@code W <= N}) the level
 * holds the whole period and never recentres on that axis; otherwise the window follows the camera in unwrapped cell
 * indices, and a raw camera coordinate is unwrapped to the nearest representative of the window's centre.
 *
 * <p>Client state, never saved or sent. Not thread safe: thread-confined to one owner (the cloud worker). The rule passes
 * share one scratch of decision buffers, so two threads passing tiles of one map (concurrent MAP jobs) would corrupt each
 * other's decisions; mesh jobs take {@link #copyTile} snapshots instead.
 */
public final class CloudMap {
    public static final int GROUPS = 3;
    public static final int LEVELS = 4;
    /** Cells per side of every level's window. */
    public static final int N = 576;
    /** Tile size in blocks (SkyTileGrid.TILE). */
    public static final int TILE_BLOCKS = 768;
    /** Reference height of every group: heights are 4-block units above this (SEA_Y - 64). */
    public static final double Y0 = 63 - 64;
    private static final int BITS = (N * N + 63) / 64;
    private static final int NO_CELL = Integer.MIN_VALUE;

    /** Why a cell changed. */
    public enum ChangeKind { RESET, EDGE, NUCLEATION, SCUD, HEIGHT, DERIVED, AGE }

    /** Observes every word change (tests and statistics). */
    public interface Listener {
        void changed(int group, int level, int cx, int cz, int oldWord, int newWord, boolean wasEdge, ChangeKind kind, long tick);
    }

    /** One level of one group. */
    static final class Level {
        final int[] words = new int[N * N];
        final short[] pending = new short[N * N];
        final long[] seeded = new long[BITS];
        final long[] edge = new long[BITS];
        boolean placed;
        int tx0;
        int tz0;

        void clear() {
            Arrays.fill(words, 0);
            Arrays.fill(pending, (short) 0);
            Arrays.fill(seeded, 0L);
            Arrays.fill(edge, 0L);
            placed = false;
            tx0 = 0;
            tz0 = 0;
        }

        boolean seeded(int slot) { return (seeded[slot >>> 6] & (1L << slot)) != 0; }

        void setSeeded(int slot, boolean v) {
            if (v) {
                seeded[slot >>> 6] |= 1L << slot;
            } else {
                seeded[slot >>> 6] &= ~(1L << slot);
            }
        }

        boolean edge(int slot) { return (edge[slot >>> 6] & (1L << slot)) != 0; }

        void setEdge(int slot, boolean v) {
            if (v) {
                edge[slot >>> 6] |= 1L << slot;
            } else {
                edge[slot >>> 6] &= ~(1L << slot);
            }
        }
    }

    /** Per-tile state of the update rules: last pass, catch-up and the nucleation ring. */
    static final class TileState {
        long lastTick;
        /** Recent precipitation, one bit per 96×96 block square. History belongs to the tile, never the ring slot. */
        long wet, confirmed;
        boolean catchUp;
        final int[] ring;
        int ringPos;
        /** Non-edge cells sampled and disagreeing, per weather second, over the last {@link #ROLL} s (one non-edge cycle). */
        static final int ROLL = 8;
        private final int[] rollSec = new int[ROLL];
        private final int[] rollSampled = new int[ROLL];
        private final int[] rollDisagree = new int[ROLL];

        TileState(long lastTick, int ringSize) {
            this.lastTick = lastTick;
            this.ring = new int[ringSize];
            Arrays.fill(ring, Integer.MIN_VALUE / 2);
            Arrays.fill(rollSec, Integer.MIN_VALUE / 2);
        }

        void rollAdd(int sec, int sampled, int disagree) {
            int b = Math.floorMod(sec, ROLL);
            if (rollSec[b] != sec) {
                rollSec[b] = sec;
                rollSampled[b] = 0;
                rollDisagree[b] = 0;
            }
            rollSampled[b] += sampled;
            rollDisagree[b] += disagree;
        }

        int rollSampled(int sec) { return rollSum(rollSampled, sec); }

        int rollDisagree(int sec) { return rollSum(rollDisagree, sec); }

        private int rollSum(int[] v, int sec) {
            int sum = 0;
            for (int b = 0; b < ROLL; b++) {
                if (sec - rollSec[b] >= 0 && sec - rollSec[b] < ROLL) {
                    sum += v[b];
                }
            }
            return sum;
        }
    }

    /** One axis of the lattice: cell arithmetic, optionally wrapped with a period. */
    static final class Axis {
        final double side;

        Axis(double side) {
            this.side = side > 0 && Double.isFinite(side) ? side : 0;
        }

        boolean wrapped() { return side > 0; }

        /** Cells per period at a level (0 when not wrapped). */
        int period(int level) {
            return side > 0 ? Math.max(1, (int) Math.ceil(side / cellSize(level) - 1e-9)) : 0;
        }

        /** True when the whole period fits the window, so the level never recentres on this axis. */
        boolean full(int level) { return side > 0 && period(level) <= N; }

        int cellOf(double coord, int level) {
            double c = cellSize(level);
            if (side <= 0) {
                return (int) Math.floor(coord / c);
            }
            int w = period(level);
            double k = Math.floor(coord / side);
            double canon = coord - k * side;
            int j = (int) Math.min(w - 1, Math.max(0, Math.floor(canon / c)));
            return (int) (k * w + j);
        }

        /** Cloud-space coordinate of the centre of cell {@code idx} (unwrapped: includes the period offset). */
        double centre(int idx, int level) {
            double c = cellSize(level);
            if (side <= 0) {
                return (idx + 0.5) * c;
            }
            int w = period(level);
            int k = Math.floorDiv(idx, w);
            int j = Math.floorMod(idx, w);
            double lo = j * c;
            double hi = Math.min((j + 1) * c, side);
            return k * side + 0.5 * (lo + hi);
        }

        /** The canonical index (the one hashed and stored for a wrapped axis). */
        int canon(int idx, int level) { return side > 0 ? Math.floorMod(idx, period(level)) : idx; }

        int slot(int idx, int level) {
            return full(level) ? Math.floorMod(idx, period(level)) : Math.floorMod(idx, N);
        }

        /** The parent at {@code level + 1} of a cell at {@code level}. */
        int parent(int idx, int level) {
            if (side <= 0) {
                return Math.floorDiv(idx, 2);
            }
            int w = period(level + 1);
            return Math.floorDiv(idx, period(level)) * w + Math.floorMod(idx, period(level)) / 2;
        }

        /** Child {@code which} (0 or 1) at {@code level - 1} of a cell at {@code level}; {@link #NO_CELL} when it does not exist. */
        int child(int idx, int level, int which) {
            if (side <= 0) {
                return idx * 2 + which;
            }
            int w = period(level);
            int w0 = period(level - 1);
            int c = Math.floorMod(idx, w) * 2 + which;
            return c < w0 ? Math.floorDiv(idx, w) * w0 + c : NO_CELL;
        }

        /** True when tile {@code t} owns cells on this axis: on a full axis only the canonical tiles (first cell inside the period). */
        boolean canonicalTile(int t, int level) {
            return !full(level) || (t >= 0 && (long) t * tileCells(level) < period(level));
        }

        /**
         * True when some child of the cell {@code idx} of {@code level} (>= 1) has a representative ({@code child + m * period})
         * inside the finer level's window that starts at tile {@code fineTx0}: the cell is then derived, not authoritative.
         */
        boolean childHeld(int fineTx0, int idx, int level) {
            for (int which = 0; which < 2; which++) {
                int c = child(idx, level, which);
                if (c != NO_CELL && repHeld(fineTx0, c, level - 1)) {
                    return true;
                }
            }
            return false;
        }

        private boolean repHeld(int tx0, int idx, int level) {
            if (full(level)) {
                return true;
            }
            int lo = tx0 * tileCells(level);
            if (side <= 0) {
                int d = idx - lo;
                return d >= 0 && d < N;
            }
            int w = period(level);
            int c = Math.floorMod(idx, w);
            long first = c + (long) w * -Math.floorDiv((long) c - lo, (long) w);
            return first < (long) lo + N;
        }

        boolean in(int tx0, int idx, int level) {
            if (full(level)) {
                return true;
            }
            int d = idx - tx0 * tileCells(level);
            return d >= 0 && d < N;
        }
    }

    private long sourceId, geometrySeed;
    private Axis ax;
    private Axis az;
    private final Level[] levels = new Level[GROUPS * LEVELS];
    private final Map<MapTile, TileState> tileStates = new HashMap<>();
    private final LinkedHashMap<MapTile, Integer> dirty = new LinkedHashMap<>();
    private Listener listener;
    private long clampedHeights;
    private final TileMapViewScratch scratch = new TileMapViewScratch();

    /** The decisions of one tile pass (sized for the largest tile, 64 x 64 cells). */
    static final class TileDecisions {
        final int[] cx = new int[64 * 64];
        final int[] cz = new int[64 * 64];
        final int[] kind = new int[64 * 64];
        final int[] tb = new int[64 * 64];
        final int[] tt = new int[64 * 64];
        final int[] flags = new int[64 * 64];
        final boolean[] derivedX = new boolean[64];
        final boolean[] derivedZ = new boolean[64];
        MapTile tile;
        int n, evaluated, resets, disagreeing;
        boolean catchUp;
    }

    /** Reusable buffers of the rules: one {@link TileDecisions} per tile of a pass. Shared by every pass of the map (thread-confined). */
    static final class TileMapViewScratch {
        private final List<TileDecisions> pool = new ArrayList<>();

        TileDecisions decisions(int i) {
            while (pool.size() <= i) {
                pool.add(new TileDecisions());
            }
            return pool.get(i);
        }
    }

    public CloudMap(long sourceId, double wrapSideX, double wrapSideZ) {
        this.sourceId = sourceId;
        this.geometrySeed = sourceId;
        this.ax = new Axis(wrapSideX);
        this.az = new Axis(wrapSideZ);
        for (int i = 0; i < levels.length; i++) {
            levels[i] = new Level();
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Geometry

    /** Cell size of a level in blocks: 12, 24, 48, 96. */
    public static double cellSize(int level) { return 12.0 * (1 << level); }

    /** Cells per tile side at a level: 64, 32, 16, 8. */
    public static int tileCells(int level) { return (int) (TILE_BLOCKS / cellSize(level)); }

    /** Tiles per window side at a level: 9, 18, 36, 72. */
    public static int tilesPerWindow(int level) { return N / tileCells(level); }

    public long sourceId() { return sourceId; }
    public long geometrySeed() { return geometrySeed; }

    public double wrapSideX() { return ax.side; }

    public double wrapSideZ() { return az.side; }

    Axis axisX() { return ax; }

    Axis axisZ() { return az; }

    public int cellX(int level, double cloudX) { return ax.cellOf(cloudX, level); }

    public int cellZ(int level, double cloudZ) { return az.cellOf(cloudZ, level); }

    public double centreX(int level, int cx) { return ax.centre(cx, level); }

    public double centreZ(int level, int cz) { return az.centre(cz, level); }

    public int canonX(int level, int cx) { return ax.canon(cx, level); }

    public int canonZ(int level, int cz) { return az.canon(cz, level); }

    public static int tileOf(int cell, int level) { return Math.floorDiv(cell, tileCells(level)); }

    /** Heights: Y in blocks to 4-block units above {@link #Y0} (unclamped). */
    public static double toUnits(double y) { return (y - Y0) / 4.0; }

    public static double toY(int units) { return Y0 + 4.0 * units; }

    Level level(int group, int level) { return levels[group * LEVELS + level]; }

    TileMapViewScratch scratch() { return scratch; }

    public long clampedHeights() { return clampedHeights; }

    void countClamp() { clampedHeights++; }

    public void setListener(Listener l) { this.listener = l; }

    // ---------------------------------------------------------------------------------------------------------
    // Source, memory

    /**
     * Sets the wrap periods (2.10). The same periods keep the sky; a changed period rebuilds the lattice and forgets every
     * cell (the cell indices mean something else). Returns whether the map was rebuilt.
     */
    public boolean ensureWrap(double sideX, double sideZ) {
        Axis nx = new Axis(sideX);
        Axis nz = new Axis(sideZ);
        if (nx.side == ax.side && nz.side == az.side) {
            return false;
        }
        ax = nx;
        az = nz;
        clear();
        return true;
    }

    /** A new source id clears the sky; the same id keeps it (a style switch keeps the sky). */
    public void ensureSource(long id) {
        if (id != sourceId) ensureSource(id, id);
    }

    /** Even a reconnect to the same sky must discard the previous level's history. */
    public boolean ensureSource(long id, long seed) {
        if (id == sourceId && seed == geometrySeed) return false;
        sourceId = id;
        geometrySeed = seed;
        clear();
        return true;
    }

    /** Forgets every cell, window, tile state and dirty key. */
    public void clear() {
        for (Level l : levels) {
            l.clear();
        }
        tileStates.clear();
        dirty.clear();
        clampedHeights = 0;
    }

    /** Bytes held by the cell arrays, pending shorts and bit sets (2.9: at most 24 MiB at N = 576). */
    public long allocatedBytes() {
        long b = 0;
        for (Level l : levels) {
            b += 4L * l.words.length + 2L * l.pending.length + 8L * l.seeded.length + 8L * l.edge.length;
        }
        return b;
    }

    /** A hash of every word, pending, seeded and edge bit, window origin and dirty key: equal maps have equal fingerprints. */
    public long fingerprint() {
        long h = sourceId;
        for (Level l : levels) {
            h = h * 31 + Arrays.hashCode(l.words);
            h = h * 31 + Arrays.hashCode(l.pending);
            h = h * 31 + Arrays.hashCode(l.seeded);
            h = h * 31 + Arrays.hashCode(l.edge);
            h = h * 31 + (l.placed ? 1 + 7L * l.tx0 + 13L * l.tz0 : 0);
        }
        for (Map.Entry<MapTile, Integer> e : dirty.entrySet()) {
            h = h * 31 + e.getKey().hashCode() * 17L + e.getValue();
        }
        return h;
    }

    // ---------------------------------------------------------------------------------------------------------
    // Windows

    /**
     * Recentres the windows of a group on the camera, in cloud space of that group (world minus its drift). A window moves
     * in whole tiles when the camera is more than one tile from its centre; the cells that enter are upsampled from the
     * coarser level (levels run coarse first, so a parent is always current).
     */
    public void recentre(int group, double camCloudX, double camCloudZ) {
        for (int lvl = LEVELS - 1; lvl >= 0; lvl--) {
            recentreLevel(group, lvl, camCloudX, camCloudZ);
        }
    }

    private void recentreLevel(int group, int lvl, double camX, double camZ) {
        Level lv = level(group, lvl);
        int tc = tileCells(lvl);
        int tpw = tilesPerWindow(lvl);
        boolean fx = ax.full(lvl), fz = az.full(lvl);
        int ctx = camTile(ax, camX, lvl, lv.placed ? lv.tx0 + tpw / 2 : 0, lv.placed && !fx);
        int ctz = camTile(az, camZ, lvl, lv.placed ? lv.tz0 + tpw / 2 : 0, lv.placed && !fz);
        if (!lv.placed) {
            lv.tx0 = fx ? 0 : ctx - tpw / 2;
            lv.tz0 = fz ? 0 : ctz - tpw / 2;
            lv.placed = true;
            return;
        }
        int otx = lv.tx0, otz = lv.tz0;
        int ntx = otx, ntz = otz;
        if (!fx && Math.abs(ctx - (otx + tpw / 2)) > 1) {
            ntx = ctx - tpw / 2;
        }
        if (!fz && Math.abs(ctz - (otz + tpw / 2)) > 1) {
            ntz = ctz - tpw / 2;
        }
        if (ntx == otx && ntz == otz) {
            return;
        }
        lv.tx0 = ntx;
        lv.tz0 = ntz;
        // Rule state of tiles that left the window is forgotten (a tile that returns starts fresh).
        final int fnx = ntx, fnz = ntz;
        tileStates.keySet().removeIf(t -> t.group() == group && t.level() == lvl
                && ((!fx && (t.tx() < fnx || t.tx() >= fnx + tpw)) || (!fz && (t.tz() < fnz || t.tz() >= fnz + tpw))));
        // A full axis never enters anything; a window axis enters the tiles outside the old window.
        int xLo = fx ? 0 : ntx, xN = fx ? (ax.period(lvl) + tc - 1) / tc : tpw;
        int zLo = fz ? 0 : ntz, zN = fz ? (az.period(lvl) + tc - 1) / tc : tpw;
        for (int tz = zLo; tz < zLo + zN; tz++) {
            for (int tx = xLo; tx < xLo + xN; tx++) {
                boolean oldX = fx || (tx >= otx && tx < otx + tpw);
                boolean oldZ = fz || (tz >= otz && tz < otz + tpw);
                if (!(oldX && oldZ)) {
                    fillEntering(group, lvl, lv, tx, tz, tc);
                }
            }
        }
    }

    private static int camTile(Axis axis, double coord, int lvl, int centreTile, boolean unwrapToCentre) {
        return Math.floorDiv(windowCell(axis, coord, lvl, centreTile, unwrapToCentre), tileCells(lvl));
    }

    /** The cell index of a coordinate; on a wrapped window axis, the representative nearest to the window's centre tile. */
    private static int windowCell(Axis axis, double coord, int lvl, int centreTile, boolean unwrapToCentre) {
        int idx = axis.cellOf(coord, lvl);
        if (axis.wrapped() && !axis.full(lvl) && unwrapToCentre) {
            int w = axis.period(lvl);
            long centreIdx = (long) centreTile * tileCells(lvl);
            idx += (int) (Math.round((centreIdx - idx) / (double) w) * w);
        }
        return idx;
    }

    /**
     * The cell index of a raw cloud-space coordinate in the group's window: on a wrapped planet the representative nearest
     * to the window (a camera that crossed the seam, or any coordinate a period away, finds the same cells).
     */
    public int windowCellX(int group, int lvl, double rawX) {
        Level lv = level(group, lvl);
        return windowCell(ax, rawX, lvl, lv.tx0 + tilesPerWindow(lvl) / 2, lv.placed);
    }

    public int windowCellZ(int group, int lvl, double rawZ) {
        Level lv = level(group, lvl);
        return windowCell(az, rawZ, lvl, lv.tz0 + tilesPerWindow(lvl) / 2, lv.placed);
    }

    /** Fills the cells of one entering tile from the coarser level (all four children take the parent's word). */
    private void fillEntering(int group, int lvl, Level lv, int tx, int tz, int tc) {
        Level pl = lvl < LEVELS - 1 ? level(group, lvl + 1) : null;
        for (int j = 0; j < tc; j++) {
            for (int i = 0; i < tc; i++) {
                int cx = tx * tc + i, cz = tz * tc + j;
                int slot = ax.slot(cx, lvl) + az.slot(cz, lvl) * N;
                int word = 0;
                boolean seeded = false;
                if (pl != null && pl.placed) {
                    int px = ax.parent(cx, lvl), pz = az.parent(cz, lvl);
                    if (inWindow(pl, lvl + 1, px, pz)) {
                        int ps = ax.slot(px, lvl + 1) + az.slot(pz, lvl + 1) * N;
                        word = MapLevels.upsample(pl.words[ps]);
                        seeded = pl.seeded(ps);
                    }
                }
                lv.words[slot] = word;
                lv.pending[slot] = 0;
                lv.setSeeded(slot, seeded);
            }
        }
        // Edge bits of the tile and the one-cell ring around it.
        for (int j = -1; j <= tc; j++) {
            for (int i = -1; i <= tc; i++) {
                int cx = tx * tc + i, cz = tz * tc + j;
                if (inWindow(lv, lvl, cx, cz)) {
                    refreshEdge(lv, lvl, cx, cz);
                }
            }
        }
    }

    boolean inWindow(Level lv, int lvl, int cx, int cz) {
        return lv.placed && ax.in(lv.tx0, cx, lvl) && az.in(lv.tz0, cz, lvl);
    }

    public boolean windowHolds(int group, int lvl, int cx, int cz) {
        return inWindow(level(group, lvl), lvl, cx, cz);
    }

    /**
     * True when the tile lies in the window of its level (a tile is never half inside: windows are whole tiles) and, on a
     * full wrapped axis, is a canonical tile: tile indices outside {@code [0, ceil(period / tileCells))} (the camera's
     * unwrapped neighbours) hold the same canonical cells as a canonical tile and are not owned by the rules.
     */
    public boolean tileInWindow(int group, int lvl, int tx, int tz) {
        int tc = tileCells(lvl);
        return ax.canonicalTile(tx, lvl) && az.canonicalTile(tz, lvl) && windowHolds(group, lvl, tx * tc, tz * tc);
    }

    /**
     * True when the cell at the finer level is held by the window through any representative of one of its children
     * ({@code child + m * period}), so the cell is derived by the cascade and the rules never write it.
     */
    public boolean cellDerivedX(int group, int lvl, int cx) {
        Level fine = lvl == 0 ? null : level(group, lvl - 1);
        return fine != null && fine.placed && ax.childHeld(fine.tx0, cx, lvl);
    }

    public boolean cellDerivedZ(int group, int lvl, int cz) {
        Level fine = lvl == 0 ? null : level(group, lvl - 1);
        return fine != null && fine.placed && az.childHeld(fine.tz0, cz, lvl);
    }

    /** True when every cell of the tile (inside the period) is derived from a finer level: nothing of it is authoritative. */
    public boolean tileDerived(int group, int lvl, int tx, int tz) {
        if (lvl == 0) {
            return false;
        }
        int tc = tileCells(lvl);
        int limX = ax.full(lvl) ? ax.period(lvl) : Integer.MAX_VALUE, limZ = az.full(lvl) ? az.period(lvl) : Integer.MAX_VALUE;
        for (int i = 0; i < tc && tx * tc + i < limX; i++) {
            if (!cellDerivedX(group, lvl, tx * tc + i)) {
                return false;
            }
        }
        for (int j = 0; j < tc && tz * tc + j < limZ; j++) {
            if (!cellDerivedZ(group, lvl, tz * tc + j)) {
                return false;
            }
        }
        return true;
    }

    /** True when the tile is in its window and not derived from a finer level: the rules evaluate it. */
    public boolean tileAuthoritative(int group, int lvl, int tx, int tz) {
        return tileInWindow(group, lvl, tx, tz) && !tileDerived(group, lvl, tx, tz);
    }

    // ---------------------------------------------------------------------------------------------------------
    // Reading

    int slotOf(int lvl, int cx, int cz) { return ax.slot(cx, lvl) + az.slot(cz, lvl) * N; }

    /** The stored word of a cell in the window; the caller checks {@link #windowHolds}. */
    int stored(Level lv, int lvl, int cx, int cz) { return lv.words[slotOf(lvl, cx, cz)]; }

    /**
     * The word of a cell: stored when its window holds it, else the coarser level's cell upsampled (on the fly, nothing is
     * written), else 0. This is what a mesh job reads for a tile finer than its authoritative level (2.4).
     */
    public int wordAt(int group, int lvl, int cx, int cz) {
        Level lv = level(group, lvl);
        if (inWindow(lv, lvl, cx, cz)) {
            return lv.words[slotOf(lvl, cx, cz)];
        }
        if (lvl < LEVELS - 1) {
            return MapLevels.upsample(wordAt(group, lvl + 1, ax.parent(cx, lvl), az.parent(cz, lvl)));
        }
        return 0;
    }

    /** The word at a cloud-space coordinate. */
    public int wordAtCoord(int group, int lvl, double cloudX, double cloudZ) {
        return wordAt(group, lvl, windowCellX(group, lvl, cloudX), windowCellZ(group, lvl, cloudZ));
    }

    public boolean isSeeded(int group, int lvl, int cx, int cz) {
        Level lv = level(group, lvl);
        return inWindow(lv, lvl, cx, cz) && lv.seeded(slotOf(lvl, cx, cz));
    }

    public boolean isEdge(int group, int lvl, int cx, int cz) {
        Level lv = level(group, lvl);
        return inWindow(lv, lvl, cx, cz) && lv.edge(slotOf(lvl, cx, cz));
    }

    /** An immutable copy of one tile (2.1). Cells outside the level's window read the coarser level upsampled. */
    public TileMapView copyTile(int group, int lvl, int tx, int tz) {
        int tc = tileCells(lvl);
        int[] w = new int[tc * tc];
        for (int j = 0; j < tc; j++) {
            for (int i = 0; i < tc; i++) {
                w[j * tc + i] = wordAt(group, lvl, tx * tc + i, tz * tc + j);
            }
        }
        return new TileMapView(new MapTile(group, lvl, tx, tz), tc, w);
    }

    // ---------------------------------------------------------------------------------------------------------
    // Dirty set

    /** The change counts of the tiles whose cells changed since they were cleared, in first-change order. */
    public Map<MapTile, Integer> dirtySnapshot() { return new LinkedHashMap<>(dirty); }

    public int dirtyCount() { return dirty.size(); }

    public int dirtyChanges(MapTile tile) { return dirty.getOrDefault(tile, 0); }

    /** Removes a tile from the dirty set (after its mesh job took a copy) and returns its change count. */
    public int takeDirty(MapTile tile) {
        Integer n = dirty.remove(tile);
        return n == null ? 0 : n;
    }

    /** Hands every dirty key to the consumer and empties the set. */
    public void drainDirty(BiConsumer<MapTile, Integer> consumer) {
        List<Map.Entry<MapTile, Integer>> all = new ArrayList<>(dirty.entrySet());
        dirty.clear();
        for (Map.Entry<MapTile, Integer> e : all) {
            consumer.accept(e.getKey(), e.getValue());
        }
    }

    private void markDirty(int group, int lvl, int cx, int cz) {
        dirty.merge(new MapTile(group, lvl, tileOf(cx, lvl), tileOf(cz, lvl)), 1, Integer::sum);
    }

    // ---------------------------------------------------------------------------------------------------------
    // Tile state (rules)

    /** Number of tiles holding rule state (bounded by the windows). */
    public int tileStateCount() { return tileStates.size(); }

    TileState tileState(MapTile tile, long tick) {
        TileState st = tileStates.get(tile);
        if (st == null) {
            int tc = tileCells(tile.level());
            st = new TileState(tick - 8 * 20, Math.max(1, tc * tc / 64));
            tileStates.put(tile, st);
        }
        return st;
    }

    // ---------------------------------------------------------------------------------------------------------
    // Writing (used by MapRules; package private)

    /** Sets a cell's word, keeps the edge bits, marks the tile dirty, notifies and cascades the derived parents. */
    boolean setWord(int group, int lvl, int cx, int cz, int word, ChangeKind kind, long tick) {
        Level lv = level(group, lvl);
        int slot = slotOf(lvl, cx, cz);
        int old = lv.words[slot];
        // Expired cooldown maintenance carries only the stamp up the derived levels.
        if (kind == ChangeKind.AGE) word = MapLevels.withStamp(old, MapLevels.stamp(word));
        if (old == word) {
            return false;
        }
        boolean wasEdge = lv.edge(slot);
        lv.words[slot] = word;
        if (kind != ChangeKind.AGE) {
            refreshEdgeAround(lv, lvl, cx, cz);
            markDirty(group, lvl, cx, cz);
        }
        if (listener != null) {
            listener.changed(group, lvl, cx, cz, old, word, wasEdge, kind, tick);
        }
        cascade(group, lvl, cx, cz, tick, kind == ChangeKind.AGE);
        return true;
    }

    private final int[] childBuf = new int[4];

    private void cascade(int group, int lvl, int cx, int cz, long tick, boolean ageOnly) {
        if (lvl >= LEVELS - 1) {
            return;
        }
        Level pl = level(group, lvl + 1);
        int px = ax.parent(cx, lvl), pz = az.parent(cz, lvl);
        if (!inWindow(pl, lvl + 1, px, pz)) {
            return;
        }
        Level lv = level(group, lvl);
        int[] kids = childBuf;
        Arrays.fill(kids, 0);
        int present = 0;
        boolean anySeeded = false;
        for (int wz = 0; wz < 2; wz++) {
            for (int wx = 0; wx < 2; wx++) {
                int kx = ax.child(px, lvl + 1, wx), kz = az.child(pz, lvl + 1, wz);
                if (kx == NO_CELL || kz == NO_CELL || !inWindow(lv, lvl, kx, kz)) {
                    continue;
                }
                int s = slotOf(lvl, kx, kz);
                kids[wz * 2 + wx] = lv.words[s];
                present |= 1 << (wz * 2 + wx);
                anySeeded |= lv.seeded(s);
            }
        }
        if (present == 0) {
            return;
        }
        long tie = MapHash.cell(geometrySeed, group, lvl + 1, ax.canon(px, lvl + 1), az.canon(pz, lvl + 1), MapHash.PURPOSE_TIE);
        int derived = MapLevels.derive(kids, present, lvl + 1, tie);
        int ps = slotOf(lvl + 1, px, pz);
        if (anySeeded) {
            pl.setSeeded(ps, true);
        }
        setWord(group, lvl + 1, px, pz, derived, ageOnly ? ChangeKind.AGE : ChangeKind.DERIVED, tick);
    }

    void setPending(int group, int lvl, int cx, int cz, short value) {
        level(group, lvl).pending[slotOf(lvl, cx, cz)] = value;
    }

    void markSeeded(int group, int lvl, int cx, int cz) {
        Level lv = level(group, lvl);
        lv.setSeeded(slotOf(lvl, cx, cz), true);
    }

    private void refreshEdgeAround(Level lv, int lvl, int cx, int cz) {
        refreshEdge(lv, lvl, cx, cz);
        refreshEdge(lv, lvl, cx - 1, cz);
        refreshEdge(lv, lvl, cx + 1, cz);
        refreshEdge(lv, lvl, cx, cz - 1);
        refreshEdge(lv, lvl, cx, cz + 1);
    }

    /** A cell is an edge when a 4-neighbour inside the window differs in its on or scud bit. */
    private void refreshEdge(Level lv, int lvl, int cx, int cz) {
        if (!inWindow(lv, lvl, cx, cz)) {
            return;
        }
        int slot = slotOf(lvl, cx, cz);
        int own = lv.words[slot] & 3;
        boolean edge = differs(lv, lvl, cx - 1, cz, own) || differs(lv, lvl, cx + 1, cz, own)
                || differs(lv, lvl, cx, cz - 1, own) || differs(lv, lvl, cx, cz + 1, own);
        lv.setEdge(slot, edge);
    }

    private boolean differs(Level lv, int lvl, int cx, int cz, int own) {
        return inWindow(lv, lvl, cx, cz) && (lv.words[slotOf(lvl, cx, cz)] & 3) != own;
    }
}
