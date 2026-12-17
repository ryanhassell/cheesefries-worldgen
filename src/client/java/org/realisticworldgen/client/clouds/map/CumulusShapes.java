package org.realisticworldgen.client.clouds.map;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The drawn shape of every cumulus, kept by id (CLOUD-MAP.md 2.5, CM-4). The weather field only gives a TARGET (the cumulus
 * envelope at its growth); the shape that is meshed is the entry here, and it changes only by capped edge flips:
 *
 * <ul>
 *   <li>on first sight the shape takes the target at once;</li>
 *   <li>afterwards a column that is off turns on only beside a column that is on (or, in an empty shape, at the target's
 *       tallest column: the nucleus), and a column that is on turns off only beside a column that is off (or the grid's
 *       border): clouds grow from their centre outward and decay from their rim inward, never in the middle;</li>
 *   <li>a column that flipped cannot flip again for {@link #HOLD_SECONDS} (30 s);</li>
 *   <li>a column evaluates every second second, at a hashed parity, so flips are spread in time and never on a schedule;</li>
 *   <li>the height of an {@code on} column moves one level layer toward the target at most every {@link #STEP_SECONDS} (5 s);
 *       a column that turns on enters no taller than its tallest neighbour;</li>
 *   <li>the flat base follows the target one layer per {@link #HOLD_SECONDS};</li>
 *   <li>time is the weather clock in seconds: a clock that does not advance changes nothing.</li>
 * </ul>
 *
 * <p>A shape with no column and no target is forgotten. Entries are LRU-bounded at {@link #MAX_IDS}; a column costs 3 bytes
 * (height and two saturating ages). Heights are in {@link #UNIT} block units at every level and a level rounds them to its
 * own layer; a change of level resamples the shape with the map's downsampling rule (a parent is on with at least half of its
 * children on, a tie broken by a fixed hash; the highest child height). Pure: no Minecraft imports. Not thread-safe by
 * itself; every method is synchronized.
 */
public final class CumulusShapes {
    public static final int MAX_IDS = 4096;
    /** Height unit in blocks. */
    public static final int UNIT = 4;
    public static final int HOLD_SECONDS = 30;
    public static final int STEP_SECONDS = 5;
    /** Largest number of one-second passes a single advance runs; a longer gap only ages the columns. */
    public static final int MAX_PASSES = 16;

    /** Cell size of a level in blocks (style A's level cells). */
    public static double cellSize(int level) {
        return 12.0 * (1 << Math.max(0, Math.min(4, level)));
    }

    /** Layer height of a level in blocks (style A's layers). */
    public static double layerSize(int level) {
        return Math.min(32.0, 4.0 * (1 << Math.max(0, Math.min(4, level))));
    }

    private static int layerUnits(int level) {
        return (int) Math.round(layerSize(level) / UNIT);
    }

    /**
     * What the field says one cumulus is now: {@code units[a * nk + b]} is the height of column {@code (i0 + a, k0 + b)} at
     * {@code level} in {@link #UNIT}-block units (0 off), a multiple of the level's layer; {@code baseY} is the flat base.
     */
    public record Target(int level, int i0, int k0, int ni, int nk, int[] units, double baseY, double cx, double cz,
                         double radius) {
        public boolean isEmpty() {
            for (int u : units) {
                if (u > 0) {
                    return false;
                }
            }
            return true;
        }
    }

    /** One kept shape. Read it only between calls into {@link CumulusShapes}. */
    public static final class Shape {
        final long id;
        long owner;
        int level, i0, k0, ni, nk;
        byte[] h, flipAge, stepAge;
        double baseY, baseAge = 255, cx, cz, radius;
        double lastSec = Double.NaN;
        int version;
        int columnsOn;

        Shape(long id) {
            this.id = id;
        }

        public long id() { return id; }

        public long owner() { return owner; }

        public int level() { return level; }

        public int i0() { return i0; }

        public int k0() { return k0; }

        public int ni() { return ni; }

        public int nk() { return nk; }

        public double baseY() { return baseY; }

        public double cx() { return cx; }

        public double cz() { return cz; }

        public double radius() { return radius; }

        /** Bumps on every change of any column, the base or the level. */
        public int version() { return version; }

        public int columnsOn() { return columnsOn; }

        public boolean isEmpty() { return columnsOn == 0; }

        /** Height of column {@code (i, k)} in units; 0 off or outside. */
        public int units(long i, long k) {
            if (i < i0 || i >= i0 + ni || k < k0 || k >= k0 + nk) {
                return 0;
            }
            return h[(int) (i - i0) * nk + (int) (k - k0)] & 0xFF;
        }

        /** Tallest column in units. */
        public int maxUnits() {
            int m = 0;
            for (byte b : h) {
                m = Math.max(m, b & 0xFF);
            }
            return m;
        }

        /** A copy of the heights, row-major in {@code i} (tests). */
        public int[] unitsCopy() {
            int[] out = new int[h.length];
            for (int j = 0; j < h.length; j++) {
                out[j] = h[j] & 0xFF;
            }
            return out;
        }

        long bytes() {
            return 3L * h.length;
        }

        private void count() {
            int n = 0;
            for (byte b : h) {
                if (b != 0) {
                    n++;
                }
            }
            columnsOn = n;
        }
    }

    private final LinkedHashMap<Long, Shape> shapes = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Shape> eldest) {
            if (size() > MAX_IDS) {
                evicted++;
                return true;
            }
            return false;
        }
    };
    private long firstSights, forgotten, evicted, flips, steps;

    /** The weather second each tile was last advanced at: a tile in it is established, so a new id there is born small. */
    private final Map<Long, Double> tileSec = new java.util.HashMap<>();

    public synchronized void clear() {
        shapes.clear();
        tileSec.clear();
    }

    public synchronized int size() {
        return shapes.size();
    }

    public synchronized long firstSights() { return firstSights; }

    public synchronized long forgotten() { return forgotten; }

    public synchronized long evicted() { return evicted; }

    public synchronized long flips() { return flips; }

    public synchronized long steps() { return steps; }

    /** Heap bytes of all column arrays (3 per column). */
    public synchronized long bytes() {
        long b = 0;
        for (Shape s : shapes.values()) {
            b += s.bytes();
        }
        return b;
    }

    public synchronized Shape get(long id) {
        return shapes.get(id);
    }

    /** The shapes owned by one tile (insertion-order independent: sorted by id). */
    public synchronized List<Shape> ofTile(long tileId) {
        List<Shape> out = new ArrayList<>();
        for (Shape s : shapes.values()) {
            if (s.owner == tileId) {
                out.add(s);
            }
        }
        out.sort((a, b) -> Long.compare(a.id, b.id));
        return out;
    }

    /**
     * Advances every shape of {@code tileId} to {@code nowSec} (the weather clock in seconds). {@code targets} holds the
     * field's cumulus of the tile by id, all at {@code level}; a shape of the tile that has no target decays. Returns whether
     * any column, base or level of any of those shapes changed (a first sight counts).
     */
    public synchronized boolean advance(long tileId, Map<Long, Target> targets, int level, double nowSec) {
        boolean changed = false;
        if (tileSec.size() > 20_000) {
            tileSec.clear();
        }
        Double prevSec = tileSec.get(tileId);
        // A tile seen before only gains a cumulus while the weather clock runs, and it gains it as a nucleus (one column) that
        // grows outward; a tile seen for the first time (a join, a camera that moved) takes its targets at once.
        boolean established = prevSec != null;
        boolean births = !established || nowSec > prevSec;
        tileSec.put(tileId, nowSec);
        for (Map.Entry<Long, Target> e : targets.entrySet()) {
            Target t = e.getValue();
            Shape s = shapes.get(e.getKey());
            if (s == null) {
                if (t == null || t.isEmpty() || !births) {
                    continue;
                }
                s = new Shape(e.getKey());
                s.owner = tileId;
                load(s, t);
                if (established) {
                    nucleate(s, t);
                }
                s.lastSec = nowSec;
                shapes.put(s.id, s);
                firstSights++;
                changed = true;
                continue;
            }
            s.owner = tileId;
            changed |= step(s, t == null || t.isEmpty() ? null : t, t == null ? level : t.level(), nowSec);
        }
        List<Shape> mine = new ArrayList<>();
        for (Shape s : shapes.values()) {
            if (s.owner == tileId && !targets.containsKey(s.id)) {
                mine.add(s);
            }
        }
        for (Shape s : mine) {
            changed |= step(s, null, level, nowSec);
            if (s.columnsOn == 0) {
                shapes.remove(s.id);
                forgotten++;
                changed = true;
            }
        }
        // A shape that emptied while a target was passed (an empty target): forgotten as well.
        for (Long id : targets.keySet()) {
            Shape s = shapes.get(id);
            if (s != null && s.columnsOn == 0 && (targets.get(id) == null || targets.get(id).isEmpty())) {
                shapes.remove(id);
                forgotten++;
                changed = true;
            }
        }
        return changed;
    }

    /** The target's tallest column, ties to the one nearest the grid middle; -1 when none. */
    private static int nucleusOf(int[] units, int ni, int nk) {
        int best = 0, at = -1;
        double bestD = Double.MAX_VALUE;
        for (int j = 0; j < units.length; j++) {
            if (units[j] <= 0) {
                continue;
            }
            double dx = j / nk - (ni - 1) / 2.0, dz = j % nk - (nk - 1) / 2.0, d = dx * dx + dz * dz;
            if (units[j] > best || (units[j] == best && d < bestD)) {
                best = units[j];
                bestD = d;
                at = j;
            }
        }
        return at;
    }

    /** Keeps only the target's tallest column, one layer tall: the cloud is born at its centre and grows from there. */
    private void nucleate(Shape s, Target t) {
        int at = nucleusOf(t.units(), t.ni(), t.nk());
        java.util.Arrays.fill(s.h, (byte) 0);
        s.h[at] = (byte) layerUnits(t.level());
        s.flipAge[at] = 0;
        s.stepAge[at] = 0;
        s.count();
    }

    private void load(Shape s, Target t) {
        s.level = t.level();
        s.i0 = t.i0();
        s.k0 = t.k0();
        s.ni = t.ni();
        s.nk = t.nk();
        int n = s.ni * s.nk;
        s.h = new byte[n];
        s.flipAge = new byte[n];
        s.stepAge = new byte[n];
        java.util.Arrays.fill(s.flipAge, (byte) 255);
        java.util.Arrays.fill(s.stepAge, (byte) 255);
        for (int j = 0; j < n; j++) {
            s.h[j] = (byte) Math.max(0, Math.min(255, t.units()[j]));
        }
        s.baseY = t.baseY();
        s.cx = t.cx();
        s.cz = t.cz();
        s.radius = t.radius();
        s.baseAge = 255;
        s.count();
        s.version++;
    }

    // ---------------------------------------------------------------------------------------------------------------

    private static long hash(long id, long i, long k) {
        long x = id * 0x9E3779B97F4A7C15L + i * 0xC2B2AE3D27D4EB4FL + k * 0x165667B19E3779F9L;
        x = (x ^ (x >>> 30)) * 0xBF58476D1CE4E5B9L;
        x = (x ^ (x >>> 27)) * 0x94D049BB133111EBL;
        return x ^ (x >>> 31);
    }

    private static int roundToLayer(int units, int layerU) {
        if (units <= 0) {
            return 0;
        }
        return Math.min(255 / layerU * layerU, Math.max(layerU, (int) Math.round((double) units / layerU) * layerU));
    }

    /** Resamples {@code s} onto level {@code lvl} and the grid {@code (ni0, nk0, nni, nnk)} of that level. */
    private void remap(Shape s, int lvl, int ni0, int nk0, int nni, int nnk) {
        int n = nni * nnk;
        byte[] nh = new byte[n];
        int layerU = layerUnits(lvl);
        for (int a = 0; a < nni; a++) {
            for (int b = 0; b < nnk; b++) {
                long I = ni0 + a, K = nk0 + b;
                int v;
                if (lvl > s.level) {
                    int sh = lvl - s.level, w = 1 << sh, total = w * w, on = 0, max = 0;
                    for (int dx = 0; dx < w; dx++) {
                        for (int dz = 0; dz < w; dz++) {
                            int u = s.units(I * w + dx, K * w + dz);
                            if (u > 0) {
                                on++;
                                max = Math.max(max, u);
                            }
                        }
                    }
                    boolean isOn = 2 * on > total || (2 * on == total && (hash(s.id, I, K) & 1) == 1);
                    v = isOn ? roundToLayer(max, layerU) : 0;
                } else if (lvl < s.level) {
                    int sh = s.level - lvl;
                    v = roundToLayer(s.units(Math.floorDiv(I, 1L << sh), Math.floorDiv(K, 1L << sh)), layerU);
                } else {
                    v = roundToLayer(s.units(I, K), layerU);
                }
                nh[a * nnk + b] = (byte) v;
            }
        }
        s.level = lvl;
        s.i0 = ni0;
        s.k0 = nk0;
        s.ni = nni;
        s.nk = nnk;
        s.h = nh;
        s.flipAge = new byte[n];
        s.stepAge = new byte[n];
        java.util.Arrays.fill(s.flipAge, (byte) 255);
        java.util.Arrays.fill(s.stepAge, (byte) 255);
        s.count();
        s.version++;
    }

    // ---------------------------------------------------------------------------------------------------------------

    private static final int[] DX = {-1, 0, 1, -1, 1, -1, 0, 1}, DZ = {-1, -1, -1, 0, 0, 1, 1, 1};

    /** One shape's step to {@code now}; returns whether anything changed. */
    private boolean step(Shape s, Target t, int lvl, double now) {
        boolean changed = false;
        if (lvl != s.level || (t != null && (t.i0() != s.i0 || t.k0() != s.k0 || t.ni() != s.ni || t.nk() != s.nk))) {
            if (t != null) {
                remap(s, t.level(), t.i0(), t.k0(), t.ni(), t.nk());
            } else if (lvl > s.level) {
                int sh = lvl - s.level;
                int a0 = (int) Math.floorDiv((long) s.i0, 1L << sh), b0 = (int) Math.floorDiv((long) s.k0, 1L << sh);
                int a1 = (int) Math.floorDiv((long) s.i0 + s.ni - 1, 1L << sh), b1 = (int) Math.floorDiv((long) s.k0 + s.nk - 1, 1L << sh);
                remap(s, lvl, a0, b0, a1 - a0 + 1, b1 - b0 + 1);
            } else {
                int sh = s.level - lvl;
                remap(s, lvl, s.i0 << sh, s.k0 << sh, s.ni << sh, s.nk << sh);
            }
            changed = true;
        }
        if (t != null) {
            s.cx = t.cx();
            s.cz = t.cz();
            s.radius = t.radius();
        }
        if (Double.isNaN(s.lastSec)) {
            s.lastSec = now;
            return changed;
        }
        if (now < s.lastSec) {
            s.lastSec = now; // the clock went back (a new world, a command): rules restart from here
            return changed;
        }
        int whole = (int) Math.min(1_000_000, Math.floor(now - s.lastSec));
        if (whole < 1) {
            return changed;
        }
        int passes = Math.min(MAX_PASSES, whole);
        long start = (long) Math.floor(s.lastSec);
        s.lastSec += whole;
        // Time the passes skipped still ages the columns (the cap counts real seconds).
        int skipped = whole - passes;
        if (skipped > 0) {
            for (int j = 0; j < s.h.length; j++) {
                s.flipAge[j] = (byte) Math.min(255, (s.flipAge[j] & 0xFF) + skipped);
                s.stepAge[j] = (byte) Math.min(255, (s.stepAge[j] & 0xFF) + skipped);
            }
            s.baseAge = Math.min(255, s.baseAge + skipped);
        }
        int layerU = layerUnits(s.level);
        double layerB = layerSize(s.level);
        int[] tgt = t == null ? null : t.units();
        int nucleus = tgt == null ? -1 : nucleusOf(tgt, s.ni, s.nk);
        for (int p = 1; p <= passes; p++) {
            long pass = start + p;
            for (int j = 0; j < s.h.length; j++) {
                s.flipAge[j] = (byte) Math.min(255, (s.flipAge[j] & 0xFF) + 1);
                s.stepAge[j] = (byte) Math.min(255, (s.stepAge[j] & 0xFF) + 1);
            }
            s.baseAge = Math.min(255, s.baseAge + 1);
            byte[] prev = s.h.clone();
            boolean anyOn = s.columnsOn > 0;
            for (int a = 0; a < s.ni; a++) {
                for (int b = 0; b < s.nk; b++) {
                    int j = a * s.nk + b;
                    if (((pass + (hash(s.id, a, b) & 1)) & 1) != 0) {
                        continue;
                    }
                    int d = prev[j] & 0xFF, want = tgt == null ? 0 : Math.max(0, tgt[j]);
                    if ((want > 0) != (d > 0)) {
                        if ((s.flipAge[j] & 0xFF) < HOLD_SECONDS) {
                            continue;
                        }
                        int onNb = 0, nbMax = 0;
                        boolean offNb = false;
                        for (int q = 0; q < 8; q++) {
                            int aa = a + DX[q], bb = b + DZ[q];
                            if (aa < 0 || aa >= s.ni || bb < 0 || bb >= s.nk) {
                                offNb = true;
                                continue;
                            }
                            int nv = prev[aa * s.nk + bb] & 0xFF;
                            if (nv > 0) {
                                onNb++;
                                nbMax = Math.max(nbMax, nv);
                            } else {
                                offNb = true;
                            }
                        }
                        if (d == 0) {
                            if (onNb > 0 || (!anyOn && j == nucleus)) {
                                int cap = onNb > 0 ? nbMax / layerU * layerU : layerU;
                                s.h[j] = (byte) Math.max(layerU, Math.min(want, Math.max(layerU, cap)));
                                s.flipAge[j] = 0;
                                s.stepAge[j] = 0;
                                flips++;
                                changed = true;
                            }
                        } else if (offNb) {
                            s.h[j] = 0;
                            s.flipAge[j] = 0;
                            flips++;
                            changed = true;
                        }
                    } else if (d > 0 && Math.abs(want - d) >= layerU && (s.stepAge[j] & 0xFF) >= STEP_SECONDS) {
                        s.h[j] = (byte) (d + (want > d ? layerU : -layerU));
                        s.stepAge[j] = 0;
                        steps++;
                        changed = true;
                    }
                }
            }
            if (t != null && Math.abs(t.baseY() - s.baseY) >= layerB && s.baseAge >= HOLD_SECONDS) {
                s.baseY += Math.signum(t.baseY() - s.baseY) * layerB;
                s.baseAge = 0;
                changed = true;
            }
            s.count();
        }
        if (changed) {
            s.version++;
        }
        return changed;
    }

    /** Test hook: the shapes (a snapshot copy). */
    public synchronized Collection<Shape> all() {
        return new ArrayList<>(shapes.values());
    }
}
