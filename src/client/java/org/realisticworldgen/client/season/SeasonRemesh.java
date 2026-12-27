package org.realisticworldgen.client.season;

import org.realisticworldgen.planet.season.GroundTint;
import org.realisticworldgen.planet.season.SeasonLocal;
import org.realisticworldgen.planet.season.SeasonWindow;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The remesh rule of SEASONS 4.10 (SN-8): tint and model choice are baked into section meshes, so a change of the season
 * display shows only after a remesh. This class decides WHICH sections to rebuild and HOW FAST; it knows no Minecraft
 * type except the snapshot of {@link SeasonClientField}: the level comes in through {@link Env}, so it is testable.
 *
 * <p><b>Key-exact.</b> A window is a grid of {@link SeasonLocal.Cell} keys, and the display at a block is a pure function of
 * the four cells around it (the tent blend of {@link SeasonLocal#sample}). So a section needs a rebuild exactly when one of
 * the cells whose influence reaches it (the cell's rectangle plus half a cell) changed its key; the cell record holds only
 * the quantised key values (never an integer season day), so a game day without a change of the field changes no key and
 * rebuilds nothing.
 *
 * <p><b>Queue.</b> A SET of section positions: a section waits once, whatever the number of keys that changed since. Each
 * {@link #tick} pops at most the budget and dirties a section only if it is still loaded and its palette may hold a
 * seasonal block ({@link Env#mayHaveSeasonal}). The first window of a world, and a window of another dimension, queue every
 * loaded section once. <b>During a catch-up</b> the changed cells are only collected, and flushed to the queue at most every
 * {@link #CATCH_UP_INTERVAL} ticks; the end of the catch-up queues every loaded section once (the final full pass), so the
 * queue drains instead of being refilled every packet.
 */
public final class SeasonRemesh implements SeasonClientField.Listener {
    /** Sections dirtied per frame at most (the client option; 0 disables the remesh). */
    public static final int SECTIONS_PER_FRAME = 48;
    /** Ticks between flushes of the collected cells while the clock is catching up. */
    public static final long CATCH_UP_INTERVAL = 200L;

    /** The level and clock this class reads and writes; the client implementation is {@link SeasonRemeshClient}. */
    public interface Env {
        int minSectionY();
        /** The highest section y (inclusive). */
        int maxSectionY();
        /** {@code {minChunkX, maxChunkX, minChunkZ, maxChunkZ}} of the columns worth looking at (the view), or null for no limit. */
        int[] viewChunks();
        boolean columnLoaded(int chunkX, int chunkZ);
        /** The section is loaded and its palette may hold a block whose look depends on the season. */
        boolean mayHaveSeasonal(int chunkX, int sectionY, int chunkZ);
        /** Ordinary field updates only need blocks with an active seasonal appearance. */
        default boolean mayHaveActiveSeasonal(int chunkX, int sectionY, int chunkZ) {
            return mayHaveSeasonal(chunkX, sectionY, chunkZ);
        }
        /** SN-15a: the section is loaded and holds a ground block (grass, ferns, bush) whose tint follows {@link GroundTint}. */
        default boolean mayHaveGround(int chunkX, int sectionY, int chunkZ) { return false; }
        void markDirty(int chunkX, int sectionY, int chunkZ);
        boolean catchingUp();
        /** The client game time in ticks. */
        long gameTime();
    }

    private final Supplier<Env> envSource;
    // A mixed section can wait for both kinds of change. One rebuild covers both even when
    // the queue drains over several ticks. Recheck the requested kinds at dispatch.
    // Keep a colour toggle distinct through both queues. Switching off still needs to
    // replace the previously baked leaf colours even after ordinary leaf updates stop.
    private static final int SEASONAL = 1, GROUND = 2, LEAF_TOGGLE = 4;
    private final LinkedHashMap<Long, Integer> queue = new LinkedHashMap<>();
    private final LinkedHashMap<Long, Integer> columns = new LinkedHashMap<>();
    // Coordinates only. Never use this hint to authorize palette reads.
    private final Set<Long> resident = new HashSet<>();
    private final int columnsPerTick;
    private final Set<Long> pendingCells = new HashSet<>();
    private final Set<Long> pendingGround = new HashSet<>();
    private SeasonClientField.Snapshot latest;
    private boolean wasCatchingUp;
    private long lastFlush = Long.MIN_VALUE / 2;
    private int perFrame = SECTIONS_PER_FRAME;

    public SeasonRemesh(Supplier<Env> envSource) {
        this(envSource, 0);
    }

    /** Zero selects immediate palette discovery. The game uses a bounded scan on its level tick. */
    SeasonRemesh(Supplier<Env> envSource, int columnsPerTick) {
        this.envSource = envSource;
        this.columnsPerTick = columnsPerTick;
    }

    /** The per-frame budget; 0 or less disables the remesh and drops what waits. */
    public void setPerFrame(int n) {
        perFrame = n;
        if (n <= 0) clear();
    }

    public int perFrame() { return perFrame; }

    /** Unique sections ready for dispatch. */
    public int queued() { return queue.size(); }

    /** Candidate columns awaiting a loaded check and palette scan. */
    int pendingColumns() { return columns.size(); }

    /** Cells collected while catching up. */
    public int pending() { return pendingCells.size() + pendingGround.size(); }

    public boolean isQueued(int cx, int sy, int cz) { return queue.containsKey(pack(cx, sy, cz)); }

    public void clear() {
        queue.clear();
        pendingCells.clear();
        columns.clear();
        lastFlush = Long.MIN_VALUE / 2;
        pendingGround.clear();
        wasCatchingUp = false;
    }

    // ---- window changes

    @Override public void windowChanged(SeasonClientField.Snapshot old, SeasonClientField.Snapshot now) {
        latest = now;
        if (perFrame <= 0) return;
        Env e = envSource.get();
        if (e == null || now == null) return;
        boolean first = old == null || !Objects.equals(old.dimension(), now.dimension());
        if (first) {
            clear();
            enqueueAll(e);
            return;
        }
        Set<Long> changed = changedCells(old.window(), now.window());
        Set<Long> changedGround = changedGroundCells(old.window(), now.window());
        if (changed.isEmpty() && changedGround.isEmpty()) return;
        if (e.catchingUp()) {
            pendingCells.addAll(changed);
            pendingGround.addAll(changedGround);
            wasCatchingUp = true;
            flushIfDue(e);
        } else {
            enqueueCells(e, now.window(), changed, changedGround);
        }
    }

    void residency(int x, int z, boolean loaded) {
        long key = pack(x, 0, z);
        if (loaded) resident.add(key);
        else resident.remove(key);
    }

    void resetResidency() { resident.clear(); }

    /** Called on disconnect: nothing may carry over to the next world. */
    public void forget() {
        clear();
        resetResidency();
        latest = null;
    }

    // ---- the frame step

    /**
     * One step: handles a catch-up transition, flushes collected cells when due, and dirties at most {@code budget} queued
     * sections. Returns the number dirtied.
     */
    public int tick(int budget) {
        Env e = envSource.get();
        if (e == null) {
            forget();
            return 0;
        }
        if (perFrame <= 0) {
            clear();
            return 0;
        }
        boolean cu = e.catchingUp();
        if (wasCatchingUp && !cu) {
            pendingCells.clear();
            pendingGround.clear();
            enqueueAll(e);
        } else if (cu) {
            flushIfDue(e);
        }
        wasCatchingUp = cu;
        if (budget <= 0) return 0;
        var scan = columns.entrySet().iterator();
        for (int i = 0; i < columnsPerTick && queue.size() < budget && scan.hasNext(); i++) {
            var entry = scan.next();
            int x = unpackX(entry.getKey()), z = unpackZ(entry.getKey()), kinds = entry.getValue();
            scan.remove();
            if (e.columnLoaded(x, z)) scanColumn(e, x, z, kinds);
        }
        int done = 0;
        // Bound stale entries too. An unload should not spend a tick walking the entire backlog.
        var it = queue.entrySet().iterator();
        for (int checked = 0; checked < budget && it.hasNext(); checked++) {
            var entry = it.next();
            long k = entry.getKey();
            int kinds = entry.getValue();
            it.remove();
            int cx = unpackX(k), sy = unpackY(k), cz = unpackZ(k);
            if (!e.columnLoaded(cx, cz)) continue;
            if (seasonalMatch(e, cx, sy, cz, kinds)
                    || ((kinds & GROUND) != 0 && e.mayHaveGround(cx, sy, cz))) {
                e.markDirty(cx, sy, cz);
                done++;
            }
        }
        return done;
    }

    private void flushIfDue(Env e) {
        if ((pendingCells.isEmpty() && pendingGround.isEmpty()) || latest == null) return;
        long now = e.gameTime();
        if (now - lastFlush < CATCH_UP_INTERVAL) return;
        lastFlush = now;
        enqueueCells(e, latest.window(), pendingCells, pendingGround);
        pendingCells.clear();
        pendingGround.clear();
    }

    // ---- which cells changed

    /** The key of a cell by its absolute (unwrapped) grid coordinates. */
    static long cellKey(int ax, int az) {
        return ((long) ax << 32) ^ (az & 0xFFFFFFFFL);
    }

    static int cellX(long k) { return (int) (k >> 32); }

    static int cellZ(long k) { return (int) k; }

    /** The cells (absolute coordinates) whose key differs between two windows; a cell in only one of them differs unless it is null there. */
    public static Set<Long> changedCells(SeasonWindow old, SeasonWindow now) {
        Set<Long> out = new HashSet<>();
        diffInto(out, old, now, now);
        diffInto(out, old, now, old);
        return out;
    }

    /** SN-15a: the cells whose {@link GroundTint#groundKey} differs (a cell in only one window differs unless it is null there). */
    public static Set<Long> changedGroundCells(SeasonWindow old, SeasonWindow now) {
        Set<Long> out = new HashSet<>();
        diffInto(out, old, now, now, true);
        diffInto(out, old, now, old, true);
        return out;
    }

    private static void diffInto(Set<Long> out, SeasonWindow old, SeasonWindow now, SeasonWindow scan) {
        diffInto(out, old, now, scan, false);
    }

    private static boolean differs(SeasonLocal.Cell a, SeasonLocal.Cell b, boolean ground) {
        if (!ground) return !Objects.equals(a, b);
        if (a == null || b == null) return a != b;
        return GroundTint.groundKey(a) != GroundTint.groundKey(b) || a.mode() != b.mode();
    }

    private static void diffInto(Set<Long> out, SeasonWindow old, SeasonWindow now, SeasonWindow scan, boolean ground) {
        for (int iz = 0; iz < scan.height(); iz++) {
            for (int ix = 0; ix < scan.width(); ix++) {
                int ax = scan.originX() + ix, az = scan.originZ() + iz;
                SeasonLocal.Cell a = old.cell(ax - old.originX(), az - old.originZ());
                SeasonLocal.Cell b = now.cell(ax - now.originX(), az - now.originZ());
                if (differs(a, b, ground)) out.add(cellKey(ax, az));
            }
        }
    }

    /** Queues every loaded leaf (seasonal) section once, for the budgeted rebuild that follows a leaf-colour switch. */
    public void requeueAll() {
        if (perFrame <= 0) return;
        Env e = envSource.get();
        if (e != null) enqueueAll(e, LEAF_TOGGLE);
    }

    // ---- from cells to sections

    private void enqueueAll(Env e) {
        enqueueAll(e, SEASONAL | GROUND);
    }

    private void enqueueAll(Env e, int kinds) {
        int[] v = e.viewChunks();
        if (v == null) return;
        for (int cx = v[0]; cx <= v[1]; cx++) {
            for (int cz = v[2]; cz <= v[3]; cz++) {
                enqueueColumn(e, cx, cz, kinds);
            }
        }
        prioritizeView(v);
    }

    private void prioritizeView(int[] v) {
        if (columns.isEmpty()) return;
        // Bound repeated jumps to one view plus still-loaded outliers. A turn or
        // a step must not erase pending work behind the camera.
        if (columns.size() > (v[1] - v[0] + 1) * (v[3] - v[2] + 1)) {
            columns.keySet().removeIf(key -> {
                int x = unpackX(key), z = unpackZ(key);
                return (x < v[0] || x > v[1] || z < v[2] || z > v[3]) && !resident.contains(key);
            });
        }
        // Promote at most nine existing candidates. Keep merged flags and FIFO order elsewhere.
        int x = v[0] + (v[1] - v[0]) / 2, z = v[2] + (v[3] - v[2]) / 2;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx != 0 || dz != 0) promote(x + dx, z + dz);
            }
        }
        promote(x, z);
    }

    private void promote(int x, int z) {
        long key = pack(x, 0, z);
        Integer kinds = columns.get(key);
        if (kinds != null) columns.putFirst(key, kinds);
    }

    private void enqueueColumn(Env e, int cx, int cz, int kinds) {
        // In the budgeted client path even an absent column spends one scan slot in tick().
        if (columnsPerTick > 0) columns.merge(pack(cx, 0, cz), kinds, (a, b) -> a | b);
        else if (e.columnLoaded(cx, cz)) scanColumn(e, cx, cz, kinds);
    }

    private static boolean seasonalMatch(Env e, int cx, int sy, int cz, int kinds) {
        if ((kinds & LEAF_TOGGLE) != 0) return e.mayHaveSeasonal(cx, sy, cz);
        return (kinds & SEASONAL) != 0 && e.mayHaveActiveSeasonal(cx, sy, cz);
    }

    private void scanColumn(Env e, int cx, int cz, int kinds) {
        int top = e.maxSectionY();
        for (int sy = e.minSectionY(); sy <= top; sy++) {
            int matches = 0;
            if (seasonalMatch(e, cx, sy, cz, kinds)) matches |= kinds & (SEASONAL | LEAF_TOGGLE);
            if ((kinds & GROUND) != 0 && e.mayHaveGround(cx, sy, cz)) matches |= GROUND;
            if (matches != 0) queue.merge(pack(cx, sy, cz), matches, (a, b) -> a | b);
        }
    }

    /**
     * Queues every loaded section of every column whose blend reaches a changed cell. A column is looked at from its own side:
     * the cells a block blends are the two nearest per axis, so the cell range of the column's block rectangle is the one to test.
     */
    private void enqueueCells(Env e, SeasonWindow w, Set<Long> changed, Set<Long> ground) {
        int[] v = e.viewChunks();
        if (v == null || v[2] > v[3]) return;
        double cb = w.cellBlocks();
        int[][] rows = new int[v[3] - v[2] + 1][];
        for (int cz = v[2]; cz <= v[3]; cz++) {
            rows[cz - v[2]] = cellRange(w, cz * 16.0 + 0.5, cz * 16.0 + 15.5, cb, false);
        }
        // Adjacent columns often blend exactly the same cells. Reuse only this
        // packet's two change bits, never residency, palette results or weights.
        int[] previousX = null;
        int[] kinds = new int[rows.length];
        boolean any = false;
        for (int cx = v[0]; cx <= v[1]; cx++) {
            int[] xr = cellRange(w, cx * 16.0 + 0.5, cx * 16.0 + 15.5, cb, true);
            if (!Arrays.equals(previousX, xr)) {
                previousX = xr;
                any = classifyRows(w, changed, ground, xr, rows, kinds);
            }
            if (!any) continue;
            for (int i = 0; i < kinds.length; i++) {
                if (kinds[i] != 0) enqueueColumn(e, cx, v[2] + i, kinds[i]);
            }
        }
        prioritizeView(v);
    }

    private static boolean classifyRows(SeasonWindow w, Set<Long> changed, Set<Long> ground,
                                        int[] xr, int[][] rows, int[] kinds) {
        boolean any = false;
        int mask = 0;
        for (int i = 0; i < rows.length; i++) {
            if (i == 0 || !Arrays.equals(rows[i - 1], rows[i])) {
                mask = touches(w, changed, xr, rows[i]) ? SEASONAL : 0;
                if (touches(w, ground, xr, rows[i])) mask |= GROUND;
            }
            kinds[i] = mask;
            any |= mask != 0;
        }
        return any;
    }

    private static boolean touches(SeasonWindow w, Set<Long> changed, int[] xr, int[] zr) {
        if (changed.isEmpty()) return false;
        for (int ix = xr[0]; ix <= xr[1]; ix++) {
            int ax = w.wrapX() ? w.originX() + Math.floorMod(ix - w.originX(), w.width()) : ix;
            for (int iz = zr[0]; iz <= zr[1]; iz++) {
                int az = w.wrapZ() ? w.originZ() + Math.floorMod(iz - w.originZ(), w.height()) : iz;
                if (changed.contains(cellKey(ax, az))) return true;
            }
        }
        return false;
    }

    /**
     * The absolute cell coordinates the block-centre span [lo, hi] blends: {@code floor(u0)} to {@code floor(u1) + 1} with
     * {@code u = (x - windowOrigin) / cb - 1/2 + origin cells}. On a wrapped planet the span is first moved into the copy of the
     * period nearest the window's middle, as {@link SeasonWindow#sample} does.
     */
    static int[] cellRange(SeasonWindow w, double lo, double hi, double cb, boolean xAxis) {
        double origin = xAxis ? w.originBlockX() : w.originBlockZ();
        int cells = xAxis ? w.width() : w.height();
        boolean wrapAxis = xAxis ? w.wrapX() : w.wrapZ();
        int originCell = xAxis ? w.originX() : w.originZ();
        double a = lo - origin, b = hi - origin;
        if (w.wrapped() && !wrapAxis) {
            double shift = Math.round((a - cells * cb / 2.0) / w.side()) * (double) w.side();
            a -= shift;
            b -= shift;
        }
        int c0 = (int) Math.floor(a / cb - 0.5), c1 = (int) Math.floor(b / cb - 0.5) + 1;
        return new int[] {originCell + c0, originCell + c1};
    }

    // ---- section position packing (26 + 26 + 12 bits)

    static long pack(int cx, int sy, int cz) {
        return ((long) cx & 0x3FFFFFFL) << 38 | ((long) cz & 0x3FFFFFFL) << 12 | ((long) (sy + 2048) & 0xFFFL);
    }

    static int unpackX(long k) { return (int) (k >> 38); }

    static int unpackZ(long k) { return (int) (((k >> 12) & 0x3FFFFFFL) << 38 >> 38); }

    static int unpackY(long k) { return (int) (k & 0xFFFL) - 2048; }
}
