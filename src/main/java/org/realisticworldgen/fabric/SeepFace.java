package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.BubbleColumnBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.realisticworldgen.planet.Lithology;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/** SV-8d (SPRINGS-VISIBLE SV-8.3 C). LOOK C, THE ROCK-FACE SPRING: a wet face cut in the head's own ground, 3 to 5 blocks tall and 4 to 8 wide,
 *  with moss streaks, and a fall of 1 or 2 blocks from a notch in it into a lobed plunge pool over a spring vent; the pool's outlet runs to
 *  the anchor, where the creek is.
 *
 *  <p>EVERY SHAPE COMES FROM THE GROUND. The head's heading picks a grid axis {@code a} (headward) and {@code lat} (across). For each contour
 *  offset {@code s} the face line sits at the first headward distance {@code L(s)} in [2, 6] where the MODEL top reaches {@code w + Hf}, so
 *  the face is curved and uneven exactly as the slope is, and its top is the real ground. The bench in front of it is cut down to the ledge
 *  {@code w + 1}; the face columns keep their ground, so the exposed face is the column's own stone. The pool is grown by least cost with
 *  value noise (lobes) from under the fall, never by a radius. All noise is read in the head's own (d, s) frame, so a translated or rotated
 *  tile gives the same plan translated or rotated.
 *
 *  <p>THE FALL. A source stands in a 1-wide notch of the face column ({@code w + F}, F = 1 or 2); its front cell is flowing water (level 1) and
 *  the cells under it down to the pool are falling water (level 8), landing in the pool over the vent's bubble column. That is what
 *  {@code FlowingFluid} leaves still (a flowing or falling cell over water or over a drop spreads nothing). The cells round the fall are
 *  open air by design (a fall you can see), so {@link SeepStart#violations} reports their open sides; {@link #fallCells} names them.
 *
 *  <p>STONE. The plan is built from the model only. The streaks' block depends on the column's stone (mossy cobblestone on stone, cobblestone,
 *  andesite, tuff, deepslate; moss on any other), which the model knows through its lithology: a {@link StoneView} model view answers it, and
 *  any other view gets moss_block (right on every stone). */
final class SeepFace implements SeepStart.Look {
    /** A model view that knows the stone of a column at a height (the lithology profile). */
    interface StoneView extends SeepStart.ModelView {
        BlockState stone(int x, int y, int z);
    }

    @Override public String id() {return "C";}

    // tunables the card names
    // RW-S1: these are the sizes of TODAY's look. They are plain (non-final) statics ONLY so the tools-only candidate sheet can try bigger ones
    // through SeepCandidate.apply; nothing in generation ever writes them, so production reads exactly these values.
    static int REACH_MIN = 2, REACH_MAX = 8, HALF_RUN = 7, WIDTH_MIN = 4, WIDTH_MAX = 8, POOL_MIN = 6, TARGET_MIN = 9, POOL_MAX = 14, EXPOSED_MIN = 12;
    /** Face height range from the ground's rise, the lowest face the loop settles for, and the fall's base height (the fall is FALL_BASE or FALL_BASE + 1). */
    static int HF_LO = 4, HF_HI = 5, FACE_FLOOR = 3, FALL_BASE = 1;

    private static final int[][] D4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int[][] D8 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    /** The block a lithology unit shows (the prototypes' mapping): used by {@link StoneView} implementations. */
    static Block rockOf(Lithology.Unit u) {
        return switch (u) {
            case ANDESITE, DIORITE -> Blocks.ANDESITE;
            case TUFF, BRECCIA, MUDSTONE -> Blocks.TUFF;
            case DEEPSLATE, GNEISS, GREYWACKE, BASALT, DOLERITE, SERPENTINITE, PERIDOTITE -> Blocks.DEEPSLATE;
            case SANDSTONE -> Blocks.SANDSTONE;
            case RED_SANDSTONE -> Blocks.RED_SANDSTONE;
            case LIMESTONE, KARST, GYPSUM, ANHYDRITE, HALITE -> Blocks.CALCITE;
            default -> Blocks.STONE;
        };
    }

    /** Stones a moss stripe grows over as mossy cobblestone; any other stone gets moss_block. */
    static boolean mossable(BlockState s) {
        return s.is(Blocks.STONE) || s.is(Blocks.COBBLESTONE) || s.is(Blocks.ANDESITE) || s.is(Blocks.TUFF) || s.is(Blocks.DEEPSLATE)
                || s.is(Blocks.COBBLED_DEEPSLATE) || s.is(Blocks.MOSSY_COBBLESTONE);
    }

    // ---------------------------------------------------------------------------------------------------------------------
    // The layout: everything the plan is made of, in the head's (d, s) frame
    // ---------------------------------------------------------------------------------------------------------------------
    /** d = headward steps from the anchor, s = steps across. */
    static final class Lay {
        String fail;
        int ax, az, lx, lz, x0, z0, w, hf, lo, hi, sf, fall;
        final int[] L = new int[2 * HALF_RUN + 1];                      // index s + HALF_RUN; 0 = no face at s
        List<int[]> pool = List.of();                                    // {d, s}, in growth order; pool.get(0) is the landing
        final Set<Long> inside = new HashSet<>();                        // fk of pool cells that are 2 deep
        List<int[]> path = List.of();                                    // the outlet from the pool to the creek
        int exposed;
        int x(int d, int s) {return x0 + d * ax + s * lx;}
        int z(int d, int s) {return z0 + d * az + s * lz;}
        int face(int s) {return L[s + HALF_RUN];}
        /** The bench's reach at s: the face line's L inside the run, the nearest end's L one column outside it. */
        int reach(int s) {
            if (s < lo - 1 || s > hi + 1) return 0;
            return face(Math.max(lo, Math.min(hi, s)));
        }
        int landingD() {return face(sf) - 1;}
        int landingX() {return x(landingD(), sf);}
        int landingZ() {return z(landingD(), sf);}
    }

    static long fk(int d, int s) {return ((long) d << 32) ^ (s & 0xFFFFFFFFL);}
    private static int clamp(int v, int a, int b) {return Math.max(a, Math.min(b, v));}
    private static double sm(double t) {return org.realisticworldgen.planet.riverform.RiverMath.smooth(t);}
    private static long nseed(SeepStart.Measures m, int salt) {return m.seed * 0x9E3779B97F4A7C15L + m.head * 0xC2B2AE3D27D4EB4FL + salt * 0x165667B19E3779F9L;}

    /** The widest rock face (4 to 8 columns, 0 for none) any of the three axes round the heading offers at this anchor: for each column across the axis,
     *  the first headward distance in [2, REACH_MAX] where the model ground reaches 3 over the water, runs of columns joined across gaps of two. The ground
     *  measure the selection law uses ({@link SeepStart#eligible}); {@link #layout} makes the face itself. */
    static int affordance(SeepStart.Window win, SeepStart.Anchor a) {
        int hx, hz;
        if (Math.abs(a.ux()) >= Math.abs(a.uz())) {hx = a.ux() >= 0 ? 1 : -1; hz = 0;} else {hx = 0; hz = a.uz() >= 0 ? 1 : -1;}
        int[][] axes = {{hx, hz}, {-hz, hx}, {hz, -hx}};
        int w = a.w(), best = 0;
        for (var ax : axes) {
            int lx = -ax[1], lz = ax[0];
            boolean[] has = new boolean[2 * HALF_RUN + 1];
            for (int s = -HALF_RUN; s <= HALF_RUN; s++) {
                for (int d = 1; d <= REACH_MAX; d++) {
                    var c = win.col(a.x() + d * ax[0] + s * lx, a.z() + d * ax[1] + s * lz);
                    if (c.wet()) break;
                    if (c.top() >= w + FACE_FLOOR) {
                        if (d >= REACH_MIN) has[s + HALF_RUN] = true;
                        else {var c2 = win.col(a.x() + REACH_MIN * ax[0] + s * lx, a.z() + REACH_MIN * ax[1] + s * lz); has[s + HALF_RUN] = !c2.wet() && c2.top() >= w + FACE_FLOOR;}
                        break;
                    }
                }
            }
            for (int gap = 1; gap <= 2; gap++) for (int s = -HALF_RUN + 1; s + gap <= HALF_RUN; s++) {
                boolean empty = true;
                for (int k = 0; k < gap; k++) if (has[s + k + HALF_RUN]) empty = false;
                if (empty && has[s - 1 + HALF_RUN] && has[s + gap + HALF_RUN]) for (int k = 0; k < gap; k++) has[s + k + HALF_RUN] = true;
            }
            for (int s0 = -1; s0 <= 1; s0++) {
                if (!has[s0 + HALF_RUN]) continue;
                int lo = s0, hi = s0;
                while (lo > -HALF_RUN && has[lo - 1 + HALF_RUN]) lo--;
                while (hi < HALF_RUN && has[hi + 1 + HALF_RUN]) hi++;
                best = Math.max(best, Math.min(WIDTH_MAX, hi - lo + 1));
            }
        }
        return best >= WIDTH_MIN ? best : 0;
    }

    /** The layout of a head's rock face, or a layout whose {@code fail} says why not. */
    static Lay layout(SeepStart.ModelView v, SeepStart.Anchor a, SeepStart.Measures m) {
        // The face is looked for headward first; where the ground there is low or open, the cliff is often beside the creek's start, so the
        // two axes across the heading are tried next (by how far each points upslope). The first axis whose face, pool and outlet fit wins.
        int hx, hz;
        if (Math.abs(a.ux()) >= Math.abs(a.uz())) {hx = a.ux() >= 0 ? 1 : -1; hz = 0;} else {hx = 0; hz = a.uz() >= 0 ? 1 : -1;}
        int[][] axes = {{hx, hz}, {-hz, hx}, {hz, -hx}};
        if (axes[1][0] * a.ux() + axes[1][1] * a.uz() < axes[2][0] * a.ux() + axes[2][1] * a.uz()) {var t = axes[1]; axes[1] = axes[2]; axes[2] = t;}
        Lay first = null;
        for (var ax : axes) {
            var l = layoutAxis(v, a, m, ax[0], ax[1]);
            if (l.fail == null) return l;
            if (first == null) first = l;
        }
        return first;
    }

    private static Lay layoutAxis(SeepStart.ModelView v, SeepStart.Anchor a, SeepStart.Measures m, int axx, int axz) {
        var win = m.win;
        var l = new Lay();
        l.ax = axx; l.az = axz;
        l.lx = -l.az; l.lz = l.ax; l.x0 = a.x(); l.z0 = a.z(); l.w = a.w();
        final int w = l.w;
        l.hf = clamp((int) Math.round(m.rise(8)), HF_LO, HF_HI);   // the top of the card's range where the ground allows; the loop below lowers it to 3 where it does not
        // the face line: the first headward distance where the real ground reaches the face's height over the pool surface; where it never
        // reaches the full height within 6 blocks, the face is lower there (never under 3), as real ground is
        for (int s = -HALF_RUN; s <= HALF_RUN; s++) {
            int found = 0;
            for (int need = l.hf; need >= FACE_FLOOR && found == 0; need--) {
                for (int d = 1; d <= REACH_MAX; d++) {
                    var c = win.col(l.x(d, s), l.z(d, s));
                    if (c.wet()) break;
                    if (c.top() >= w + need) {
                        found = d;
                        if (d < REACH_MIN) {    // a rise right at the anchor: the face stands one column back, where the ground still holds that height
                            var c2 = win.col(l.x(REACH_MIN, s), l.z(REACH_MIN, s));
                            found = !c2.wet() && c2.top() >= w + need ? REACH_MIN : 0;
                        }
                        break;
                    }
                }
            }
            l.L[s + HALF_RUN] = found;
        }
        // up to two columns the ground leaves out between two that have a face take the nearer neighbour's (a heightfield is bumpy)
        for (int gap = 1; gap <= 2; gap++) for (int s = -HALF_RUN + 1; s + gap < HALF_RUN + 1; s++) {
            boolean empty = true;
            for (int k = 0; k < gap; k++) if (l.L[s + k + HALF_RUN] != 0) empty = false;
            if (!empty || l.L[s - 1 + HALF_RUN] == 0 || l.L[s + gap + HALF_RUN] == 0) continue;
            int d = Math.min(l.L[s - 1 + HALF_RUN], l.L[s + gap + HALF_RUN]);
            boolean ok = true;
            for (int k = 0; k < gap; k++) {var c = win.col(l.x(d, s + k), l.z(d, s + k)); if (c.wet() || c.top() < w + FACE_FLOOR) ok = false;}
            if (ok) for (int k = 0; k < gap; k++) l.L[s + k + HALF_RUN] = d;
        }
        if (STRAIGHT_FACE) for (int s = -HALF_RUN; s <= HALF_RUN; s++) if (l.face(s) > 0) l.L[s + HALF_RUN] = 3;
        int s0 = l.face(0) > 0 ? 0 : l.face(1) > 0 ? 1 : l.face(-1) > 0 ? -1 : 99;
        if (s0 == 99) {
            var sb = new StringBuilder();
            for (int s = -2; s <= 2; s++) {sb.append('['); for (int d = 0; d <= REACH_MAX; d++) sb.append(win.top(l.x(d, s), l.z(d, s)) - w).append(' '); sb.append(']');}
            l.fail = "NOFACE: no headward ground reaches " + (w + FACE_FLOOR) + " within " + REACH_MAX + " (hf " + l.hf + ", axis " + l.ax + "," + l.az + ", heading " + String.format(java.util.Locale.ROOT, "%.2f,%.2f", a.ux(), a.uz()) + ", tops over w at s -2..2 " + sb + ")";
            return l;
        }
        int lo = s0, hi = s0;
        while (lo > -HALF_RUN && l.face(lo - 1) > 0) lo--;
        while (hi < HALF_RUN && l.face(hi + 1) > 0) hi++;
        while (hi - lo + 1 > WIDTH_MAX) {if (-lo > hi) lo++; else hi--;}
        if (hi - lo + 1 < WIDTH_MIN) {l.fail = "NARROW: face " + (hi - lo + 1) + " wide (L " + java.util.Arrays.toString(l.L) + ", hf " + l.hf + ")"; return l;}
        l.lo = lo; l.hi = hi;
        // the fall: the column of greatest drainage across the face, away from its two ends
        var acc = drainage(win, a.x(), a.z());
        var cands = new ArrayList<Integer>();
        for (int s = lo + 1; s <= hi - 1; s++) cands.add(s);
        final int[] ls = l.L;
        cands.sort(Comparator.<Integer>comparingInt(s -> -acc.at(l.x(ls[s + HALF_RUN] + 1, s), l.z(ls[s + HALF_RUN] + 1, s)))
                .thenComparingInt(Math::abs).thenComparingInt(s -> s));
        String why = "no fall column";
        int tried = 0;
        for (int sf : cands) {
            if (tried++ >= 3) break;
            l.sf = sf;
            l.fall = l.hf >= HF_LO && win.top(l.x(l.face(sf), sf), l.z(l.face(sf), sf)) - w >= HF_LO ? FALL_BASE + 1 : FALL_BASE;   // a fall of 2 where the ground at the notch allows it
            int dl = l.landingD();
            var lc = win.col(l.landingX(), l.landingZ());
            if (dl < 1 || lc.wet() || lc.top() < w) {why = "landing at s " + sf + " is not ground over the pool surface"; continue;}
            why = growAll(v, l, win, m);
            if (why == null) break;
        }
        if (why != null) {l.fail = why; return l;}
        int ex = 0;
        var poolCells = new HashSet<Long>();
        for (var c : l.pool) poolCells.add(fk(c[0], c[1]));
        for (var c : l.path) poolCells.add(fk(c[0], c[1]));
        for (int s = lo; s <= hi; s++) {
            int top = win.top(l.x(l.face(s), s), l.z(l.face(s), s));
            ex += top - w - 1 + (poolCells.contains(fk(l.face(s) - 1, s)) ? 1 : 0);
        }
        l.exposed = ex;
        if (ex < EXPOSED_MIN) {l.fail = "SMALL: " + ex + " exposed face blocks"; return l;}
        return l;
    }

    /** Revert-proof switch (a straight face at L = 3): a constant, so production never reads a mutable flag. */
    private static final boolean STRAIGHT_FACE = false;

    private static boolean benchOk(Lay l, SeepStart.Window win, int d, int s, int dMin) {
        if (s < l.lo - 1 || s > l.hi + 1 || d < dMin || d > l.reach(s) - 1) return false;
        var c = win.col(l.x(d, s), l.z(d, s));
        return !c.wet() && c.top() >= l.w;
    }

    /** The pool and its outlet. Null when both fit, else the refusal. */
    private static String growAll(SeepStart.ModelView v, Lay l, SeepStart.Window win, SeepStart.Measures m) {
        double moist = m.ground.moisture();
        int n = clamp((int) Math.round(TARGET_MIN + (POOL_MAX - TARGET_MIN) * sm((moist - .4) / .4)), POOL_MIN, POOL_MAX);
        List<int[]> pool = null;
        for (int attempt = 0; attempt < 6 && pool == null; attempt++) {
            var g = grow(l, win, nseed(m, 1 + attempt), n);
            if (g.size() < POOL_MIN) continue;
            var cells = new HashSet<Long>();
            for (var c : g) cells.add(SeepStart.key(l.x(c[0], c[1]), l.z(c[0], c[1])));
            if (SeepStart.circularity(cells) > .80 || SeepStart.isDisc(cells)) continue;
            pool = g;
        }
        if (pool == null) return "SHAPE: no lobed pool of at least " + POOL_MIN + " cells grows at the fall";
        l.pool = pool;
        var in = new HashSet<Long>();
        for (var c : pool) in.add(fk(c[0], c[1]));
        l.inside.clear();
        l.inside.add(fk(pool.get(0)[0], pool.get(0)[1]));                 // the landing is always deep (the vent's)
        for (var c : pool) {
            boolean all = true;
            for (int[] dd : D4) {
                int nd = c[0] + dd[0], ns = c[1] + dd[1];
                if (in.contains(fk(nd, ns))) continue;
                if (ns >= l.lo && ns <= l.hi && nd >= l.face(ns)) continue;   // the face stands there
                all = false;
            }
            if (all) l.inside.add(fk(c[0], c[1]));
        }
        var deep = new HashSet<>(l.inside);
        for (long k : deep) {
            if (k == fk(pool.get(0)[0], pool.get(0)[1])) continue;
            int d = (int) (k >> 32), s = (int) k, nb = 0;
            for (int[] dd : D8) if (deep.contains(fk(d + dd[0], s + dd[1]))) nb++;
            if (nb < 2) l.inside.remove(k);
        }
        var path = outlet(l, win, m, in);
        if (path == null) return "OUTLET: no way from the pool to the creek over the bench";
        l.path = path;
        return null;
    }

    /** Least-cost growth of {@code n} pool cells from the landing over the bench: lobes from value noise, a little longer along the face. */
    private static List<int[]> grow(Lay l, SeepStart.Window win, long ns, int n) {
        var out = new ArrayList<int[]>();
        var seen = new HashSet<Long>();
        var pq = new PriorityQueue<double[]>(Comparator.comparingDouble(e -> e[0]));
        pq.add(new double[]{0, l.landingD(), l.sf});
        while (!pq.isEmpty() && out.size() < n) {
            var e = pq.poll();
            int d = (int) e[1], s = (int) e[2];
            if (!seen.add(fk(d, s))) continue;
            out.add(new int[]{d, s});
            for (int[] dd : D4) {
                int nd = d + dd[0], nsx = s + dd[1];
                if (seen.contains(fk(nd, nsx)) || (nd == 0 && nsx == 0) || !benchOk(l, win, nd, nsx, 0)) continue;     // the row of the anchor too: steep ground leaves the bench only 2 deep
                double noise = RiverHeadDecoration.vnoise(ns, nd, nsx);
                pq.add(new double[]{e[0] + (dd[0] != 0 ? 1.25 : 1.0) * (1 + .8 * (2 * noise - 1)), nd, nsx});
            }
        }
        return out;
    }

    /** The outlet: least cost over the bench from the pool to the anchor (a dry line) or to a cell beside the model's river water (a channel head). */
    private static List<int[]> outlet(Lay l, SeepStart.Window win, SeepStart.Measures m, Set<Long> pool) {
        var a = m.anchor;
        boolean dry = !a.channelHead();
        var pq = new PriorityQueue<double[]>(Comparator.comparingDouble(e -> e[0]));
        var parent = new HashMap<Long, int[]>();
        var seen = new HashSet<Long>();
        for (var c : l.pool) {pq.add(new double[]{0, c[0], c[1]}); parent.put(fk(c[0], c[1]), null);}
        long ns = nseed(m, 11);
        int[] goal = null;
        while (!pq.isEmpty()) {
            var e = pq.poll();
            int d = (int) e[1], s = (int) e[2];
            if (!seen.add(fk(d, s))) continue;
            boolean isPool = pool.contains(fk(d, s));
            if (!isPool && reached(l, win, a, dry, d, s)) {goal = new int[]{d, s}; break;}
            if (isPool && !dry && reached(l, win, a, false, d, s)) return List.of();
            if (isPool && dry && d == 0 && s == 0) return List.of();
            for (int[] dd : D4) {
                int nd = d + dd[0], nsx = s + dd[1];
                if (seen.contains(fk(nd, nsx)) || pool.contains(fk(nd, nsx))) continue;
                if (!benchOk(l, win, nd, nsx, 0)) continue;
                double noise = RiverHeadDecoration.vnoise(ns, nd, nsx);
                var key = fk(nd, nsx);
                if (!parent.containsKey(key)) parent.put(key, new int[]{d, s});
                pq.add(new double[]{e[0] + 1 + .6 * noise, nd, nsx});
            }
        }
        if (goal == null) return null;
        var path = new ArrayList<int[]>();
        int[] c = goal;
        while (c != null && !pool.contains(fk(c[0], c[1]))) {path.add(c); c = parent.get(fk(c[0], c[1]));}
        java.util.Collections.reverse(path);
        return path;
    }

    private static boolean reached(Lay l, SeepStart.Window win, SeepStart.Anchor a, boolean dry, int d, int s) {
        if (dry) return d == 0 && s == 0;
        int x = l.x(d, s), z = l.z(d, s);
        for (int[] dd : D4) {
            var c = win.col(x + dd[0], z + dd[1]);
            if (c.river() && c.waterTop() == a.w()) return true;
        }
        return false;
    }

    /** D8 flow accumulation over the 21 x 21 model window round the anchor; {@code at(x, z)} is the number of cells draining through it. */
    interface Acc {int at(int x, int z);}

    private static Acc drainage(SeepStart.Window win, int cx, int cz) {
        final int R = 10, N = 2 * R + 1;
        int[] h = new int[N * N], acc = new int[N * N];
        Integer[] order = new Integer[N * N];
        for (int j = 0; j < N; j++) for (int i = 0; i < N; i++) {h[j * N + i] = win.top(cx - R + i, cz - R + j); acc[j * N + i] = 1; order[j * N + i] = j * N + i;}
        java.util.Arrays.sort(order, Comparator.<Integer>comparingInt(k -> -h[k]).thenComparingInt(k -> k));
        for (int k : order) {
            int i = k % N, j = k / N, best = -1;
            double drop = 0;
            for (int[] dd : D8) {
                int ni = i + dd[0], nj = j + dd[1];
                if (ni < 0 || nj < 0 || ni >= N || nj >= N) continue;
                double dz = (h[k] - h[nj * N + ni]) / Math.hypot(dd[0], dd[1]);
                if (dz > drop) {drop = dz; best = nj * N + ni;}
            }
            if (best >= 0) acc[best] += acc[k];
        }
        return (x, z) -> {
            int i = x - cx + R, j = z - cz + R;
            return i < 0 || j < 0 || i >= N || j >= N ? 0 : acc[j * N + i];
        };
    }

    // ---------------------------------------------------------------------------------------------------------------------
    // The plan
    // ---------------------------------------------------------------------------------------------------------------------
    @Override public SeepStart.Outcome build(SeepStart.ModelView v, SeepStart.Anchor a, SeepStart.Measures m) {
        var l = layout(v, a, m);
        if (l.fail != null) return SeepStart.Outcome.refuse(l.fail);
        var win = m.win;
        final int w = l.w;
        var b = new SeepStart.Builder(a, m, "C", v.wrapSide());
        var cutKeys = new HashSet<Long>();
        var water = new HashSet<Long>();                                  // fk of every water column (pool, outlet, the anchor of a dry line)
        var wet = new ArrayList<int[]>();
        for (var c : l.pool) {wet.add(c); water.add(fk(c[0], c[1]));}
        for (var c : l.path) {wet.add(c); water.add(fk(c[0], c[1]));}
        if (!a.channelHead() && water.add(fk(0, 0))) wet.add(new int[]{0, 0});
        // 1. the bench: cut down to the ledge w + 1
        for (int s = l.lo - 1; s <= l.hi + 1; s++) for (int d = 1; d <= l.reach(s) - 1; d++) {
            if (water.contains(fk(d, s))) continue;
            int x = l.x(d, s), z = l.z(d, s), top = win.top(x, z);
            if (top < w + 1) continue;
            for (int y = w + 2; y <= top + 1; y++) {b.cut(x, y, z); cutKeys.add(SeepStart.key3(x, y, z));}
        }
        var decor = new LinkedHashMap<Long, SeepStart.Put>();
        // 2. the water: pool, outlet, anchor. Depth 1 at the shore and 2 inside; mud floor (in the decoration, so a lone floor block is dropped)
        var mud = Blocks.MUD.defaultBlockState();
        for (var c : wet) {
            int x = l.x(c[0], c[1]), z = l.z(c[0], c[1]), top = win.top(x, z);
            for (int y = w + 1; y <= top + 1; y++) {b.cut(x, y, z); cutKeys.add(SeepStart.key3(x, y, z));}
            boolean deep = l.inside.contains(fk(c[0], c[1]));
            b.water(x, w, z);
            if (deep) {b.water(x, w - 1, z); set(decor, x, w - 2, z, mud);} else set(decor, x, w - 1, z, mud);
        }
        // 3. the vent under the fall
        int lx = l.landingX(), lz = l.landingZ();
        set(decor, lx, w - 2, lz, RiverHeadDecoration.vent().defaultBlockState());
        var column = Blocks.BUBBLE_COLUMN.defaultBlockState().setValue(BubbleColumnBlock.DRAG_DOWN, false);
        b.put(lx, w - 1, lz, column);
        b.put(lx, w, lz, column);
        // 4. the fall: a source in the notch of the face column, flowing water in front of it, falling water down to the pool
        int fx = l.x(l.face(l.sf), l.sf), fz = l.z(l.face(l.sf), l.sf);
        b.water(fx, w + l.fall, fz);
        b.put(lx, w + l.fall, lz, Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 1));
        for (int y = w + 1; y < w + l.fall; y++) b.fall(lx, y, lz);
        for (int y = w + 1; y <= w + l.fall; y++) for (int[] dd : D4) {
            int nx = lx + dd[0], nz = lz + dd[1];
            if (cutKeys.contains(SeepStart.key3(nx, y, nz))) b.put(nx, y, nz, Blocks.AIR.defaultBlockState());   // open air round the fall, not a wall
        }
        // 5. the decoration, pruned by the no-speckle rule before it is written
        decorate(v, l, m, win, water, decor);
        if (!SPECKLE_MOSS) prune(decor);
        for (var p : decor.values()) b.put(p.x(), p.y(), p.z(), p.state());
        if (!a.channelHead()) b.run(a);
        var out = b.build(v);
        if (out.plan() == null) return out;
        var vis = SeepStart.visibility(out.plan());
        if (vis.extent() < 6 || vis.relief() < 3) return SeepStart.Outcome.refuse("SMALL: extent " + vis.extent() + ", relief " + vis.relief());
        return out;
    }

    /** The cells of the plan that are the fall: its flowing front cell and the falling cells under it, as {x, y, z}. */
    static List<int[]> fallCells(Lay l) {
        var out = new ArrayList<int[]>();
        for (int y = l.w + 1; y <= l.w + l.fall; y++) out.add(new int[]{l.landingX(), y, l.landingZ()});
        return out;
    }

    private static void decorate(SeepStart.ModelView v, Lay l, SeepStart.Measures m, SeepStart.Window win, Set<Long> water, Map<Long, SeepStart.Put> decor) {
        final int w = l.w;
        long streakSeed = nseed(m, 21), fernSeed = nseed(m, 31);
        // the damp lip: moss over the ledge on the shore of the water (a band, 4-distance 1)
        for (int s = l.lo - 1; s <= l.hi + 1; s++) for (int d = 0; d <= l.reach(s) - 1; d++) {
            if (water.contains(fk(d, s)) || (d == 0 && s == 0)) continue;
            boolean shore = false;
            for (int[] dd : D4) if (water.contains(fk(d + dd[0], s + dd[1]))) shore = true;
            int x = l.x(d, s), z = l.z(d, s);
            if (shore && win.top(x, z) >= w + 1 && (d > 0 || win.top(x, z) == w + 1)) set(decor, x, w + 1, z, Blocks.MOSS_BLOCK.defaultBlockState());
        }
        // the face: soil rows, moss streaks
        var poolSet = new HashSet<Long>();
        for (var c : l.pool) poolSet.add(fk(c[0], c[1]));
        for (var c : l.path) poolSet.add(fk(c[0], c[1]));
        // soil depth is smooth: three model reads (both ends and the middle of the face) and a linear blend between them, not one per column
        int mid = (l.lo + l.hi) / 2;
        double soilLo = v.soilDepth(l.x(l.face(l.lo), l.lo), l.z(l.face(l.lo), l.lo)), soilMid = v.soilDepth(l.x(l.face(mid), mid), l.z(l.face(mid), mid)),
                soilHi = v.soilDepth(l.x(l.face(l.hi), l.hi), l.z(l.face(l.hi), l.hi));
        for (int s = l.lo; s <= l.hi; s++) {
            int d = l.face(s), x = l.x(d, s), z = l.z(d, s), top = win.top(x, z);
            double dep = s <= mid ? (mid == l.lo ? soilMid : soilLo + (soilMid - soilLo) * (s - l.lo) / (mid - l.lo))
                    : soilMid + (soilHi - soilMid) * (s - mid) / (l.hi - mid);
            int soilBottom = dep <= 0 ? top : top - (int) Math.ceil(dep) + 1;
            for (int y = Math.max(w + 2, soilBottom); y <= top - 1; y++) set(decor, x, y, z, Blocks.ROOTED_DIRT.defaultBlockState());
            boolean fallCol = s == l.sf;
            boolean near = Math.abs(s - l.sf) <= 1;
            boolean streak = near || RiverHeadDecoration.vnoise(streakSeed, s, 17.0) > .55;
            if (!streak) continue;
            int y0 = fallCol ? w + l.fall + 1 : poolSet.contains(fk(d - 1, s)) ? w + 1 : w + 2;
            int len = fallCol ? 2 : 2 + (int) Math.floor(Math.min(.999, RiverHeadDecoration.vnoise(streakSeed, s, 53.0)) * (l.hf - 1));
            int y1 = Math.min(y0 + len - 1, Math.min(top - 1, soilBottom - 1));
            if (y1 - y0 + 1 < 2) continue;
            // The generation view is not a StoneView, so it cannot read the stone: a streak is mossy cobblestone or moss by a seeded noise per face column
            // (never per block), and a StoneView that knows the stone has the last word. Either block reads as a mossy stripe on the stone.
            boolean seeded = RiverHeadDecoration.vnoise(streakSeed, s, 91.0) > .5;
            for (int y = y0; y <= y1; y++) {
                boolean mossy = v instanceof StoneView sv ? mossable(sv.stone(x, y, z)) : seeded;
                BlockState st = mossy ? Blocks.MOSSY_COBBLESTONE.defaultBlockState() : Blocks.MOSS_BLOCK.defaultBlockState();
                if (SPECKLE_MOSS && ((x * 7 + y * 13 + z * 5) & 1) == 0) continue;
                set(decor, x, y, z, st);
            }
        }
        // ferns on the face top and just behind it, in clumps (the soil of the face column stands for the two cells behind it)
        for (int s = l.lo; s <= l.hi; s++) for (int d = l.face(s); d <= l.face(s) + 1; d++) {
            int x = l.x(d, s), z = l.z(d, s);
            var c = win.col(x, z);
            double dep = s <= mid ? (mid == l.lo ? soilMid : soilLo + (soilMid - soilLo) * (s - l.lo) / (mid - l.lo))
                    : soilMid + (soilHi - soilMid) * (s - mid) / (l.hi - mid);
            if (c.wet() || dep < .8 || RiverHeadDecoration.vnoise(fernSeed, d, s) <= .5) continue;
            int y = c.top() + 1;
            if (RiverHeadDecoration.vnoise(fernSeed, d + 40.0, s + 40.0) > .72) {
                set(decor, x, y, z, Blocks.LARGE_FERN.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER));
                set(decor, x, y + 1, z, Blocks.LARGE_FERN.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER));
            } else set(decor, x, y, z, Blocks.FERN.defaultBlockState());
        }
        // floors under the water are mud; they are written by the caller, not pruned
    }

    /** Revert-proof switch (moss per block): a constant, so production never reads a mutable flag. */
    private static final boolean SPECKLE_MOSS = false;

    private static void set(Map<Long, SeepStart.Put> decor, int x, int y, int z, BlockState s) {
        decor.put(SeepStart.key3(x, y, z), new SeepStart.Put(x, y, z, s, false));
    }

    /** The decoration families of the no-speckle rule (SV-8.1). */
    static int family(BlockState s) {
        if (s.is(Blocks.MOSS_BLOCK) || s.is(Blocks.MOSSY_COBBLESTONE) || s.is(Blocks.MOSS_CARPET)) return 1;
        if (s.is(Blocks.ROOTED_DIRT) || s.is(Blocks.COARSE_DIRT)) return 2;
        if (s.is(Blocks.FERN) || s.is(Blocks.LARGE_FERN)) return 3;
        if (s.is(Blocks.MUD) || s.is(RiverHeadDecoration.vent())) return 4;
        return 0;
    }

    /** Drops every decoration block with fewer than 2 same-family 8-neighbours on its layer that is not part of a vertical run of 2 or more;
     *  drops plant clumps of fewer than 3 columns. Repeats until nothing changes. */
    static void prune(Map<Long, SeepStart.Put> decor) {
        boolean changed = true;
        while (changed) {
            changed = false;
            var drop = new ArrayList<Long>();
            for (var e : decor.entrySet()) {
                var p = e.getValue();
                int f = family(p.state());
                if (f == 0 || f == 3 || p.state().is(RiverHeadDecoration.vent())) continue;
                if (f != 4 && (same(decor, p.x(), p.y() - 1, p.z(), f) || same(decor, p.x(), p.y() + 1, p.z(), f))) continue;
                int n = 0;
                for (int dy = f == 4 ? -1 : 0; dy <= (f == 4 ? 1 : 0); dy++)      // a floor under water steps by one between shallow and deep
                    for (int[] dd : D8) if (same(decor, p.x() + dd[0], p.y() + dy, p.z() + dd[1], f)) n++;
                if (f == 4 && same(decor, p.x(), p.y() - 1, p.z(), f)) n++;
                if (f == 4 && same(decor, p.x(), p.y() + 1, p.z(), f)) n++;
                if (n < 2) drop.add(e.getKey());
            }
            for (var k : drop) {decor.remove(k); changed = true;}
            // plants: components of columns (8-connected) of at least 3
            var cols = new HashMap<Long, List<Long>>();
            for (var e : decor.entrySet()) if (family(e.getValue().state()) == 3) cols.computeIfAbsent(SeepStart.key(e.getValue().x(), e.getValue().z()), k -> new ArrayList<>()).add(e.getKey());
            var left = new HashSet<>(cols.keySet());
            while (!left.isEmpty()) {
                long start = left.iterator().next();
                var comp = new ArrayList<Long>();
                var stack = new ArrayList<Long>();
                stack.add(start); left.remove(start);
                while (!stack.isEmpty()) {
                    long k = stack.remove(stack.size() - 1);
                    comp.add(k);
                    int x = (int) (k >> 32), z = (int) k;
                    for (int[] dd : D8) {long nk = SeepStart.key(x + dd[0], z + dd[1]); if (left.remove(nk)) stack.add(nk);}
                }
                if (comp.size() < 3) for (long k : comp) for (long pk : cols.get(k)) {decor.remove(pk); changed = true;}
            }
        }
    }

    private static boolean same(Map<Long, SeepStart.Put> decor, int x, int y, int z, int family) {
        var q = decor.get(SeepStart.key3(x, y, z));
        return q != null && family(q.state()) == family;
    }
}
