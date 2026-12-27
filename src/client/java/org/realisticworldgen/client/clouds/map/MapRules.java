package org.realisticworldgen.client.clouds.map;

import java.util.Arrays;
import java.util.List;

/**
 * The update rules of the cloud map (CLOUD-MAP.md 2.2). The weather field is only a <em>target</em>: a cell changes only
 * at a cloud edge or after a hold, except where successive observations confirm a bank.
 * All changes of occupancy respect the same 30 s cooldown. Each column keeps its local coverage threshold,
 * and its heights move one level layer at a time. All times are weather ticks (20 per second); a held weather clock stops every
 * rule because nothing here reads another clock.
 *
 * <p>{@link #passTiles} evaluates the due cells of any number of tiles of one group at one tick against a {@link Target}.
 * All decisions of all the tiles are taken first, from the state at the start of the call, and then applied in the canonical
 * order (level, tile z, tile x), so the order in which a caller lists the tiles does not decide who flips; {@link #pass} is
 * the one-tile form and, called tile after tile, is order dependent. Heights are re-checked against the live neighbours when
 * applied, so two neighbours stepping in opposite directions in one pass can never break the one-layer rule. Randomness is a
 * hash of {@code (geometrySeed, group, level, canonical cell, purpose)}. A cell is written by exactly one rule pass: cells derived
 * from a finer level (any representative of a child inside the finer window, so also across a wrap seam) and the cells beyond
 * the period of a full wrapped axis are skipped. Thread-confined: the passes of a map share one scratch.
 *
 * <p>Pure: no Minecraft types. The caller (CM-3) turns a captured {@code TileColumns} into a {@link Target}.
 */
public final class MapRules {
    /** A cell that changed {@code on} (or scud) cannot change it again for this many weather seconds. */
    public static final int FLIP_CAP_SECONDS = 30;
    /** Base or top moves at most one level layer per cell per this many weather seconds. */
    public static final int HEIGHT_STEP_SECONDS = 10;
    /** A non-edge cell's target must disagree this long before the cell nucleates. */
    public static final int NUCLEATION_HOLD_SECONDS = 60;
    /** The same hold under catch-up. */
    public static final int CATCHUP_HOLD_SECONDS = 5;
    /** Edge cells are evaluated every this many ticks, by level (1, 2, 4, 8 s). */
    public static final int[] EDGE_EVAL_TICKS = {20, 40, 80, 160};
    /** Non-edge cells are evaluated every 8 s. */
    public static final int NON_EDGE_EVAL_TICKS = 160;
    /** An edge flip waits for a hashed delay in [0, 2) s, in half seconds. */
    public static final int EDGE_DELAY_HALF_SECONDS = 4;
    /** Hysteresis band of the on test (total width; half on each side). */
    public static final double HYSTERESIS = 0.03;
    /** A cover at or above this is a closed deck: on everywhere. */
    public static final double CLOSED_COVER = 0.999;
    /** Catch-up starts above this share of disagreeing cells and ends below {@link #CATCHUP_END_SHARE}. */
    public static final double CATCHUP_START_SHARE = 0.25;
    public static final double CATCHUP_END_SHARE = 0.10;
    /** Nucleations per tile per minute: one per this many cells. */
    public static final int NUCLEATION_CELLS_PER_PER_MINUTE = 64;

    private static final int PENDING_VALID = 0x8000;
    private static final int SINCE_SHIFT = 7;
    private static final int HSTAMP_MASK = 0x7F;
    private static final int SINCE_CLAMP_HALF = 200;

    private static final int STAMP_PERIOD = MapLevels.STAMP_MASK + 1;
    private static final int K_RESET = 1, K_FLIP = 2, K_SCUD = 3, K_HEIGHT = 4, K_AGE = 5;

    private MapRules() {}

    /** The target of the deck of one group at one point of cloud space. */
    public static final class Sample {
        /** Cover 0 to 1 (CL-9's textured cover). */
        public double cover;
        /** Base and top in blocks. */
        public double baseY;
        public double topY;
        /** The scud rule of today (rain above its intensity). */
        public boolean scud;
        /** Airborne weather layers. Solid rain decks and synthetic map probes keep their supplied shape. */
        public boolean sculpted;
        /** Local precipitation confirms a bank arriving over a previously clear column. */
        public boolean precipitating;
    }

    /** The weather field as seen by the map: a pure function of the point (and what the caller captured). */
    public interface Target {
        /** Fills {@code out} for the cell centred at cloud-space {@code (x, z)}; returns false when the group has no deck there. */
        boolean sample(int group, int level, double x, double z, Sample out);
    }

    /** Counts of one pass. */
    public record Result(int evaluated, int resets, int edgeFlips, int nucleations, int scudFlips, int heightSteps,
                         int disagreeing, boolean catchUp) {
        public static final Result NONE = new Result(0, 0, 0, 0, 0, 0, 0, false);

        public int flips() { return edgeFlips + nucleations + scudFlips; }
    }

    // ---------------------------------------------------------------------------------------------------------
    // The noise theta (map frame)

    private static final double COARSE = 384.0;
    private static final double FINE = 96.0;
    private static final int RANK_POINTS = 2048;
    private static float[] rankTable;

    /** A smooth value noise of two octaves in [-1, 1], fixed in the map frame (and periodic on a wrapped axis). */
    static double noise(long seed, int group, double x, double z, double sideX, double sideZ) {
        double a = octave(seed, group, MapHash.PURPOSE_NOISE_COARSE, x, z, COARSE, sideX, sideZ);
        double b = octave(seed, group, MapHash.PURPOSE_NOISE_FINE, x, z, FINE, sideX, sideZ);
        return 0.65 * a + 0.35 * b;
    }

    static double octave(long seed, int group, int purpose, double x, double z, double lambda, double sideX, double sideZ) {
        int px = sideX > 0 ? Math.max(1, (int) Math.round(sideX / lambda)) : 0;
        int pz = sideZ > 0 ? Math.max(1, (int) Math.round(sideZ / lambda)) : 0;
        double lx = px > 0 ? sideX / px : lambda;
        double lz = pz > 0 ? sideZ / pz : lambda;
        double cx = sideX > 0 ? x - Math.floor(x / sideX) * sideX : x;
        double cz = sideZ > 0 ? z - Math.floor(z / sideZ) * sideZ : z;
        double tx = cx / lx, tz = cz / lz;
        int ix = (int) Math.floor(tx), iz = (int) Math.floor(tz);
        double fx = smooth(tx - ix), fz = smooth(tz - iz);
        int jx = px > 0 ? Math.floorMod(ix, px) : ix, jz = pz > 0 ? Math.floorMod(iz, pz) : iz;
        int kx = px > 0 ? Math.floorMod(ix + 1, px) : ix + 1, kz = pz > 0 ? Math.floorMod(iz + 1, pz) : iz + 1;
        double v00 = lattice(seed, group, purpose, jx, jz), v10 = lattice(seed, group, purpose, kx, jz);
        double v01 = lattice(seed, group, purpose, jx, kz), v11 = lattice(seed, group, purpose, kx, kz);
        double top = v00 + (v10 - v00) * fx, bottom = v01 + (v11 - v01) * fx;
        return top + (bottom - top) * fz;
    }

    private static double smooth(double t) { return t * t * (3 - 2 * t); }

    private static double lattice(long seed, int group, int purpose, int ix, int iz) {
        return 2 * MapHash.unit(MapHash.cell(seed, group, 0, ix, iz, purpose)) - 1;
    }

    /** The noise value as a rank in [0, 1]: uniform over the plane, so the clouded share of a deck equals its cover. */
    static double rank(double n) {
        float[] t = rankTable();
        int lo = 0, hi = t.length - 1;
        if (n <= t[0]) {
            return 0;
        }
        if (n >= t[hi]) {
            return 1;
        }
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (t[mid] <= n) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        double f = (n - t[lo]) / Math.max(1e-12, t[hi] - t[lo]);
        return (lo + f) / (t.length - 1);
    }

    private static synchronized float[] rankTable() {
        if (rankTable == null) {
            int samples = 1 << 17;
            float[] v = new float[samples];
            for (int i = 0; i < samples; i++) {
                long h = MapHash.mix(0x5EEDL + i);
                double x = MapHash.unit(h) * 2.0e6, z = MapHash.unit(MapHash.mix(h)) * 2.0e6;
                v[i] = (float) noise(0x5EEDL, 0, x, z, 0, 0);
            }
            Arrays.sort(v);
            float[] t = new float[RANK_POINTS + 1];
            for (int i = 0; i <= RANK_POINTS; i++) {
                t[i] = v[(int) Math.min(samples - 1, (long) i * samples / RANK_POINTS)];
            }
            rankTable = t;
        }
        return rankTable;
    }

    /**
     * The threshold of a cell: a rank-uniform value noise in the map frame (384 and 96 blocks) plus a 0.02 hashed per-cell
     * jitter. A cell is on when the deck's cover exceeds it, so the clouded share equals the cover and a broken deck forms
     * patches of 100 to 400 blocks with their own edges.
     */
    public static double theta(CloudMap map, int group, int level, int cx, int cz) {
        double x = map.centreX(level, cx), z = map.centreZ(level, cz);
        double r = rank(noise(map.geometrySeed(), group, x, z, map.wrapSideX(), map.wrapSideZ()));
        long h = MapHash.cell(map.geometrySeed(), group, level, map.canonX(level, cx), map.canonZ(level, cz), MapHash.PURPOSE_JITTER);
        return Math.max(0, Math.min(1, r + 0.02 * (MapHash.unit(h) - 0.5)));
    }

    // ---------------------------------------------------------------------------------------------------------
    // The pass

    private static boolean targetOn(boolean has, double cover, double theta, boolean currentlyOn, boolean seeded) {
        if (!has || !(cover > 0)) {
            return false;
        }
        if (cover >= CLOSED_COVER) {
            return true;
        }
        double band = seeded ? HYSTERESIS / 2 : 0;
        return currentlyOn ? cover > theta - band : cover > theta + band;
    }

    /**
     * Evaluates the due cells of one tile at weather tick {@code tick}: {@link #passTiles} of that one tile. Does nothing for
     * a tile outside its level's window, a tile derived from a finer level, or (on a full wrapped axis) a non-canonical tile.
     *
     * <p>Calling this for several tiles of the same tick, one after another, is order <em>dependent</em>: the first tile's
     * applied flips change the live edge bits that the next tile's decisions read. A caller with more than one tile per tick
     * uses {@link #passTiles}.
     */
    public static Result pass(CloudMap map, int group, int level, int tx, int tz, long tick, Target target) {
        return passTiles(map, group, tick, target, List.of(new MapTile(group, level, tx, tz))).get(0);
    }

    /**
     * The canonical entry point (CLOUD-MAP.md 2.2: the order of evaluation never matters): evaluates every given tile of one
     * group (any mix of levels) at one tick. The decisions of all the tiles are taken first, from the state at the start of
     * the call, and only then applied, in the canonical order (level, then tile z, then tile x, whatever order the caller
     * listed them in), so the same map, target and tick end in the same state for any order of {@code tiles}. Returns one
     * {@link Result} per listed tile, in the listed order ({@link Result#NONE} for a duplicate or a tile that is not
     * evaluated). Cells that are derived from a finer level, and the cells beyond the period of a full wrapped axis, belong
     * to another tile and are never evaluated here.
     *
     * <p>Thread-confined: all passes of a map share one scratch, so two concurrent calls on one map corrupt each other.
     */
    public static List<Result> passTiles(CloudMap map, int group, long tick, Target target, List<MapTile> tiles) {
        int m = tiles.size();
        Integer[] order = new Integer[m];
        for (int i = 0; i < m; i++) {
            if (tiles.get(i).group() != group) {
                throw new IllegalArgumentException("tile of another group: " + tiles.get(i));
            }
            order[i] = i;
        }
        Arrays.sort(order, (a, b) -> {
            MapTile ta = tiles.get(a), tb = tiles.get(b);
            int c = Integer.compare(ta.level(), tb.level());
            if (c == 0) {
                c = Integer.compare(ta.tz(), tb.tz());
            }
            if (c == 0) {
                c = Integer.compare(ta.tx(), tb.tx());
            }
            return c;
        });
        Result[] out = new Result[m];
        Arrays.fill(out, Result.NONE);
        int[] owner = new int[m];
        int used = 0;
        MapTile prev = null;
        for (int oi = 0; oi < m; oi++) {
            MapTile t = tiles.get(order[oi]);
            if (t.equals(prev)) {
                continue;
            }
            prev = t;
            CloudMap.TileDecisions d = map.scratch().decisions(used);
            if (decide(map, t, tick, target, d)) {
                owner[used++] = order[oi];
            }
        }
        for (int k = 0; k < used; k++) {
            out[owner[k]] = apply(map, map.scratch().decisions(k), tick);
        }
        return Arrays.asList(out);
    }

    /** Takes the decisions of one tile from the current state; updates rule state and age stamps only before apply. */
    private static boolean decide(CloudMap map, MapTile tile, long tick, Target target, CloudMap.TileDecisions d) {
        int group = tile.group(), level = tile.level(), tx = tile.tx(), tz = tile.tz();
        if (!map.tileAuthoritative(group, level, tx, tz)) {
            return false;
        }
        CloudMap.TileState st = map.tileState(tile, tick);
        CloudMap.Level lv = map.level(group, level);
        int tc = CloudMap.tileCells(level);
        int sec = (int) (tick / 20);
        int half = (int) (tick / 10);
        long last = st.lastTick;
        st.lastTick = tick;
        // Only a retained finest tile has no finer writer since lastTick. A large forward
        // jump can skip the stamp maintenance interval or land inside a false cooldown.
        boolean leap = level == 0 && tick - last >= 20L * (STAMP_PERIOD / 2);
        // Establish the bank on two observations. Up to two normal sampling cycles allow
        // for a late or missed pass. Same-tick repeats and stale tiles never qualify.
        long recent = tick > last && tick - last <= 2 * NON_EDGE_EVAL_TICKS ? st.wet : 0;
        long arriving = recent & ~st.confirmed;
        long wet = 0;
        boolean catchUp = st.catchUp;
        int edgeTicks = Math.max(5, EDGE_EVAL_TICKS[level] >> (catchUp ? 1 : 0));
        int nonEdgeTicks = Math.max(5, NON_EDGE_EVAL_TICKS >> (catchUp ? 1 : 0));
        int holdHalf = 2 * (catchUp ? CATCHUP_HOLD_SECONDS : NUCLEATION_HOLD_SECONDS);
        long geometrySeed = map.geometrySeed();
        // Cells derived from a finer level are written by its cascade only; cells beyond a full axis' period are the first
        // cells of tile 0 and belong to that tile.
        boolean[] derivedX = d.derivedX, derivedZ = d.derivedZ;
        int limX = map.axisX().full(level) ? map.axisX().period(level) : Integer.MAX_VALUE;
        int limZ = map.axisZ().full(level) ? map.axisZ().period(level) : Integer.MAX_VALUE;
        for (int i = 0; i < tc; i++) {
            derivedX[i] = map.cellDerivedX(group, level, tx * tc + i);
            derivedZ[i] = map.cellDerivedZ(group, level, tz * tc + i);
        }
        Sample s = new Sample();
        int n = 0, evaluated = 0, disagreeing = 0, resets = 0, sampled = 0, sampledDisagree = 0;
        for (int j = 0; j < tc; j++) {
            for (int i = 0; i < tc; i++) {
                int cx = tx * tc + i, cz = tz * tc + j;
                if (cx >= limX || cz >= limZ || (derivedX[i] && derivedZ[j])) {
                    continue;
                }
                int slot = map.slotOf(level, cx, cz);
                boolean seeded = lv.seeded(slot);
                boolean edge = lv.edge(slot);
                int word = lv.words[slot];
                int ccx = map.canonX(level, cx), ccz = map.canonZ(level, cz);
                long region = 1L << ((j * 8 / tc) * 8 + (i * 8 / tc));
                boolean extra = false;
                if (seeded) {
                    if (leap) {
                        int age = MapLevels.stampAge(word, sec);
                        if (age < FLIP_CAP_SECONDS || age >= STAMP_PERIOD / 2) {
                            word = MapLevels.withStamp(word, sec - STAMP_PERIOD / 8);
                            map.setWord(group, level, cx, cz, word, CloudMap.ChangeKind.AGE, tick);
                        }
                    }
                    int e = edge ? edgeTicks : nonEdgeTicks;
                    int phase = (int) Long.remainderUnsigned(MapHash.cell(geometrySeed, group, level, ccx, ccz, MapHash.PURPOSE_PHASE), e);
                    if (Math.floorDiv(tick + phase, e) <= Math.floorDiv(last + phase, e)) {
                        // Give a new bank one coherent pass over empty cells. Otherwise
                        // isolated first pixels can be trapped by the 30 s flip cooldown.
                        if ((arriving & region) == 0 || MapLevels.isOn(word)) continue;
                        extra = true;
                    }
                }
                evaluated++;
                s.precipitating = false;
                boolean has = target.sample(group, level, map.centreX(level, cx), map.centreZ(level, cz), s);
                if (extra && !(has && s.precipitating)) continue;
                double th = !has ? 1 : s.sculpted
                        ? CloudForms.threshold(map.geometrySeed(), group, map.centreX(level, cx), map.centreZ(level, cz),
                                map.wrapSideX(), map.wrapSideZ())
                        : theta(map, group, level, cx, cz);
                boolean on = MapLevels.isOn(word);
                boolean tOn = targetOn(has, s.cover, th, on, seeded);
                if (s.precipitating && has && s.cover > HYSTERESIS / 2) wet |= region;
                if (extra && !tOn) continue;
                boolean tScud = tOn && s.scud;
                if (tOn && s.sculpted) CloudForms.shape(s, group, th);
                int tb = MapLevels.quantise(CloudMap.toUnits(s.baseY), level);
                int tt = MapLevels.quantise(CloudMap.toUnits(s.topY), level);
                if (has && (CloudMap.toUnits(s.topY) > MapLevels.MAX_UNITS || CloudMap.toUnits(s.baseY) < 0)) {
                    map.countClamp();
                }
                int ls = MapLevels.layerUnits(level);
                if (tt < tb + ls) {
                    tt = Math.min((MapLevels.MAX_UNITS / ls) * ls, tb + ls);
                }
                if (!seeded) {
                    d.cx[n] = cx;
                    d.cz[n] = cz;
                    d.kind[n] = K_RESET;
                    d.flags[n] = (tOn ? 1 : 0) | (tScud ? 2 : 0);
                    d.tb[n] = tb;
                    d.tt[n] = tt;
                    n++;
                    resets++;
                    continue;
                }
                boolean disagree = tOn != on || (on && tOn && tScud != MapLevels.isScud(word));
                if (!edge) {
                    sampled++;
                }
                int pend = lv.pending[slot] & 0xFFFF;
                boolean valid = (pend & PENDING_VALID) != 0;
                int hstamp = pend & HSTAMP_MASK;
                // The height stamp never ages past 100 s, so its 7 bits cannot alias.
                if (((sec - hstamp) & HSTAMP_MASK) > 100) {
                    hstamp = (sec - 100) & HSTAMP_MASK;
                }
                if (!disagree) {
                    lv.pending[slot] = (short) hstamp;
                    if (on && tOn) {
                        int hage = (sec - hstamp) & HSTAMP_MASK;
                        if (hage >= HEIGHT_STEP_SECONDS && (tb != MapLevels.base(word) || tt != MapLevels.top(word))) {
                            d.cx[n] = cx;
                            d.cz[n] = cz;
                            d.kind[n] = K_HEIGHT;
                            d.tb[n] = tb;
                            d.tt[n] = tt;
                            d.flags[n] = 0;
                            n++;
                            continue;
                        }
                    }
                    if (ageSettled(word, sec) != word) {
                        d.cx[n] = cx;
                        d.cz[n] = cz;
                        d.kind[n++] = K_AGE;
                    }
                    continue;
                }
                disagreeing++;
                if (!edge) {
                    sampledDisagree++;
                }
                int since;
                if (!valid) {
                    since = half & 0xFF;
                } else {
                    since = (pend >>> SINCE_SHIFT) & 0xFF;
                    if (((half - since) & 0xFF) > SINCE_CLAMP_HALF) {
                        since = (half - SINCE_CLAMP_HALF) & 0xFF;
                    }
                }
                lv.pending[slot] = (short) (PENDING_VALID | (since << SINCE_SHIFT) | hstamp);
                int ageHalf = (half - since) & 0xFF;
                boolean scudOnly = on && tOn;
                // A sustained front can establish new cells across open sky.
                // The threshold, cooldown, clearing and height rules still apply.
                boolean arrival = tOn && !on && s.precipitating && (recent & region) != 0;
                int need;
                if (arrival) {
                    need = 0;
                } else if (edge) {
                    need = (int) (MapHash.cell(geometrySeed, group, level, ccx, ccz, MapHash.PURPOSE_DELAY) % EDGE_DELAY_HALF_SECONDS);
                    need = Math.floorMod(need, EDGE_DELAY_HALF_SECONDS);
                } else {
                    need = holdHalf;
                }
                if (ageHalf < need || MapLevels.stampAge(word, sec) < FLIP_CAP_SECONDS) {
                    continue;
                }
                if (!arrival && !edge && !catchUp) {
                    // Nucleation: at most one per 64 cells of a tile per minute.
                    int oldest = st.ring[st.ringPos];
                    if (sec - oldest < 60) {
                        continue;
                    }
                    st.ring[st.ringPos] = sec;
                    st.ringPos = (st.ringPos + 1) % st.ring.length;
                }
                d.cx[n] = cx;
                d.cz[n] = cz;
                d.kind[n] = scudOnly ? K_SCUD : K_FLIP;
                d.flags[n] = (tOn ? 1 : 0) | (tScud ? 2 : 0) | (edge ? 4 : 0);
                d.tb[n] = tb;
                d.tt[n] = tt;
                n++;
            }
        }
        if (tick != last) {
            st.confirmed = wet & recent;
            st.wet = wet;
        }
        // Judge catch-up over a rolling eight seconds of non-edge samples.
        st.rollAdd(sec, sampled, sampledDisagree);
        int rollSampled = st.rollSampled(sec);
        if (rollSampled >= 16) {
            double share = st.rollDisagree(sec) / (double) rollSampled;
            if (share > CATCHUP_START_SHARE) {
                st.catchUp = true;
            } else if (share < CATCHUP_END_SHARE) {
                st.catchUp = false;
            }
        }
        d.tile = tile;
        d.n = n;
        d.evaluated = evaluated;
        d.resets = resets;
        d.disagreeing = disagreeing;
        d.catchUp = catchUp;
        return true;
    }

    // A top or base step, even one held back by a neighbour, must not starve this
    // maintenance. A real flip stays untouched, as does an apparent short rewind.
    private static int ageSettled(int word, int sec) {
        int age = MapLevels.stampAge(word, sec);
        return age >= STAMP_PERIOD / 4 && age < STAMP_PERIOD / 2
                ? MapLevels.withStamp(word, sec - STAMP_PERIOD / 8) : word;
    }

    /** Applies the decisions of one tile, in cell order, with the live neighbours for the heights. */
    private static Result apply(CloudMap map, CloudMap.TileDecisions d, long tick) {
        int group = d.tile.group(), level = d.tile.level();
        CloudMap.Level lv = map.level(group, level);
        int sec = (int) (tick / 20);
        int n = d.n;
        int edgeFlips = 0, nucleations = 0, scudFlips = 0, steps = 0;
        for (int k = 0; k < n; k++) {
            int cx = d.cx[k], cz = d.cz[k];
            int slot = map.slotOf(level, cx, cz);
            int old = lv.words[slot];
            int kind = d.kind[k];
            int flags = d.flags[k];
            boolean tOn = (flags & 1) != 0, tScud = (flags & 2) != 0, edge = (flags & 4) != 0;
            int ls = MapLevels.layerUnits(level);
            switch (kind) {
                case K_AGE -> map.setWord(group, level, cx, cz, ageSettled(old, sec),
                        CloudMap.ChangeKind.AGE, tick);
                case K_RESET -> {
                    int w = tOn ? MapLevels.word(true, tScud, d.tb[k], d.tt[k], sec - FLIP_CAP_SECONDS)
                            : MapLevels.word(false, false, 0, 0, sec - FLIP_CAP_SECONDS);
                    lv.setSeeded(slot, true);
                    lv.pending[slot] = (short) ((sec - HEIGHT_STEP_SECONDS) & HSTAMP_MASK);
                    map.setWord(group, level, cx, cz, w, CloudMap.ChangeKind.RESET, tick);
                }
                case K_FLIP -> {
                    int w;
                    if (!tOn) {
                        w = MapLevels.word(false, false, 0, 0, sec);
                    } else {
                        int[] bt = liveClamp(map, lv, level, cx, cz, d.tb[k], d.tt[k], ls);
                        w = MapLevels.word(true, tScud, bt[0], bt[1], sec);
                    }
                    lv.pending[slot] = (short) ((sec - 0) & HSTAMP_MASK);
                    if (map.setWord(group, level, cx, cz, w, edge ? CloudMap.ChangeKind.EDGE : CloudMap.ChangeKind.NUCLEATION, tick)) {
                        if (edge) {
                            edgeFlips++;
                        } else {
                            nucleations++;
                        }
                    }
                }
                case K_SCUD -> {
                    int w = MapLevels.withStamp(MapLevels.withScud(old, tScud), sec);
                    int hs = lv.pending[slot] & HSTAMP_MASK;
                    lv.pending[slot] = (short) hs;
                    if (map.setWord(group, level, cx, cz, w, CloudMap.ChangeKind.SCUD, tick)) {
                        scudFlips++;
                    }
                }
                case K_HEIGHT -> {
                    if (!MapLevels.isOn(old)) {
                        break;
                    }
                    int b = MapLevels.base(old), t = MapLevels.top(old);
                    int nb = step(b, d.tb[k], ls), nt = step(t, d.tt[k], ls);
                    if (nb != b && !neighboursWithin(map, lv, level, cx, cz, nb, true, ls)) {
                        nb = b;
                    }
                    if (nt != t && !neighboursWithin(map, lv, level, cx, cz, nt, false, ls)) {
                        nt = t;
                    }
                    if (nt < nb + ls) {
                        nt = t;
                        if (nt < nb + ls) {
                            nb = b;
                        }
                    }
                    int settled = ageSettled(old, sec);
                    if (nb != b || nt != t) {
                        lv.pending[slot] = (short) (sec & HSTAMP_MASK);
                        if (map.setWord(group, level, cx, cz, MapLevels.withHeights(settled, nb, nt), CloudMap.ChangeKind.HEIGHT, tick)) {
                            steps++;
                        }
                    } else if (settled != old) {
                        map.setWord(group, level, cx, cz, settled, CloudMap.ChangeKind.AGE, tick);
                    }
                }
                default -> throw new IllegalStateException("kind " + kind);
            }
        }
        return new Result(d.evaluated, d.resets, edgeFlips, nucleations, scudFlips, steps, d.disagreeing, d.catchUp);
    }

    private static int step(int cur, int target, int ls) {
        if (target > cur) {
            return Math.min(target, cur + ls);
        }
        if (target < cur) {
            return Math.max(target, cur - ls);
        }
        return cur;
    }

    /** True when every on 4-neighbour's base (or top) is within one layer of {@code value}. */
    private static boolean neighboursWithin(CloudMap map, CloudMap.Level lv, int level, int cx, int cz, int value, boolean base, int ls) {
        for (int d = 0; d < 4; d++) {
            int nx = cx + (d == 0 ? -1 : d == 1 ? 1 : 0), nz = cz + (d == 2 ? -1 : d == 3 ? 1 : 0);
            if (!map.inWindow(lv, level, nx, nz)) {
                continue;
            }
            int w = lv.words[map.slotOf(level, nx, nz)];
            if (MapLevels.isOn(w) && Math.abs((base ? MapLevels.base(w) : MapLevels.top(w)) - value) > ls) {
                return false;
            }
        }
        return true;
    }

    /** The target heights of a new on cell, kept within one layer of its on neighbours (live state). */
    private static int[] liveClamp(CloudMap map, CloudMap.Level lv, int level, int cx, int cz, int tb, int tt, int ls) {
        int bLo = 0, bHi = MapLevels.MAX_UNITS, tLo = 0, tHi = MapLevels.MAX_UNITS;
        boolean any = false;
        for (int d = 0; d < 4; d++) {
            int nx = cx + (d == 0 ? -1 : d == 1 ? 1 : 0), nz = cz + (d == 2 ? -1 : d == 3 ? 1 : 0);
            if (!map.inWindow(lv, level, nx, nz)) {
                continue;
            }
            int w = lv.words[map.slotOf(level, nx, nz)];
            if (MapLevels.isOn(w)) {
                any = true;
                bLo = Math.max(bLo, MapLevels.base(w) - ls);
                bHi = Math.min(bHi, MapLevels.base(w) + ls);
                tLo = Math.max(tLo, MapLevels.top(w) - ls);
                tHi = Math.min(tHi, MapLevels.top(w) + ls);
            }
        }
        int b = tb, t = tt;
        if (any) {
            b = clampRange(tb, bLo, bHi, level);
            t = clampRange(tt, tLo, tHi, level);
        }
        int max = (MapLevels.MAX_UNITS / ls) * ls;
        if (t < b + ls) {
            t = Math.min(max, b + ls);
        }
        return new int[] {b, t};
    }

    private static int clampRange(int v, int lo, int hi, int level) {
        if (lo > hi) {
            return MapLevels.quantise((lo + hi) / 2.0, level);
        }
        return Math.max(lo, Math.min(hi, v));
    }
}
