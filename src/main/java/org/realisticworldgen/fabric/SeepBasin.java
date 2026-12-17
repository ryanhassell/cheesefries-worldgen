package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BubbleColumnBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.realisticworldgen.planet.riverform.RiverMath;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.WeakHashMap;

/** SV-8c (SPRINGS-VISIBLE 8.3 B). LOOK B, THE BUBBLING SPRING POOL. A lobed pool of 10 to 30 water cells at the head's one surface
 *  {@code w}, cut into ground that stands level with the water or up to two blocks over it, with 1 to 3 spring vents under bubble columns, a
 *  damp margin of mud and moss, ferns in clumps, and (warm heads) sugar cane on the mud. The pool touches the creek: at a channel head it
 *  stands beside the model's river water, on a dry line it holds the wet start and the run carries its water down.
 *
 *  <p>EVERYTHING COMES FROM THE GROUND. The pool is grown from the creek by least cost over the model's own columns whose top lies in
 *  {@code [w, w+2]} and whose four neighbours all stand at least {@code w} (or are the head's own water): so the ground itself holds the
 *  water, no berm is built and no cell needs a high rim. The cost carries smooth value noise of 3-block scale (lobes) and is dearer across
 *  the heading than along it. No radius, no template; a try whose outline is too round (circularity above .80, or a disc) is regrown with
 *  stronger noise and more elongation, and refused (SHAPE) when none is lobed enough.
 *
 *  <p>SIZE FROM THE GROUND AND THE MOISTURE: {@code N = clamp(round(10 + 20 sm((m-.4)/.4) min(1, avail/30)), 10, 30)}, where {@code avail}
 *  is the connected supply of pool ground beside the creek. Fewer than 10 cells grow: refuse SMALL.
 *
 *  <p>DEPTH. Floor {@code w-1} at shore distance 1, {@code w-2} inside, {@code w-3} under a vent. A vent is a spring_vent with a
 *  bubble column to the surface; vents sit on the deepest cells farthest from the shore, at least 3 apart.
 *
 *  <p>NO SPECKLE. The margin is bands by distance from the pool (ring 1 mud, ring 2 moss or coarse dirt), kept only where a block has two
 *  same-family neighbours; plants only in clumps. A lone block or plant is dropped.
 *
 *  <p>SEAM. The plan reads the model only; nothing here reads a canvas. */
final class SeepBasin implements SeepStart.Look {
    private static final int N = SeepStart.WINDOW, O = SeepStart.HALF;
    /** RW-S1: today's reach and pool-size range. Plain statics ONLY so the tools-only candidate sheet can try bigger ones through
     *  {@link SeepCandidate#apply}; generation never writes them, so production reads exactly these values. */
    static int R = 8, CELLS_LO = 10, CELLS_HI = 30;
    private static final int[][] D4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    /** Noise amplitude and the across-heading cost factor of each regrowth try (the shape ladder). */
    private static final double[][] TRIES = {{.75, 1.3}, {.9, 1.6}, {.9, 2.0}, {.95, 2.5}, {.95, 3.2}, {.9, 1.6}, {.95, 2.0}, {1.0, 2.5}, {1.0, 3.0}, {1.0, 3.6}};

    /** What a built plan measured (tests and tools). {@code pool} is the water columns of the pool itself (not the run). */
    public record Stats(int cells, int target, int avail, int vents, List<int[]> ventAt, int shore, int dripleaf, int cane, int tries, Set<Long> pool) {}
    /** Test and tool bookkeeping only: off in production, so a build takes no lock and keeps no reference. A test or the census turns it on with {@link #recordStats}. */
    private static volatile boolean statsOn;
    private static final Map<SeepStart.Plan, Stats> STATS = Collections.synchronizedMap(new WeakHashMap<>());
    static void recordStats(boolean on) {statsOn = on;}
    static Stats stats(SeepStart.Plan p) {return STATS.get(p);}

    /** Tests only: the two reverts the card's proofs name. DISC grows by radius (no noise cost, no shape gate); SPECKLE puts the margin per block
     *  by a roll and skips the filters. Never set in generation. */
    static volatile boolean DISC = false, SPECKLE = false;

    @Override public String id() {return "B";}

    @Override public SeepStart.Outcome build(SeepStart.ModelView view, SeepStart.Anchor anchor, SeepStart.Measures m) {
        return new Job(view, anchor, m).run();
    }

    private static final class B {
        static final BlockState MUD = Blocks.MUD.defaultBlockState(), MOSS = Blocks.MOSS_BLOCK.defaultBlockState(), COARSE = Blocks.COARSE_DIRT.defaultBlockState(),
                FERN = Blocks.FERN.defaultBlockState(), CANE = Blocks.SUGAR_CANE.defaultBlockState(),
                SMALL_LO_W = Blocks.SMALL_DRIPLEAF.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true),
                SMALL_UP = Blocks.SMALL_DRIPLEAF.defaultBlockState().setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER),
                LARGE_LO = Blocks.LARGE_FERN.defaultBlockState().setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER),
                LARGE_UP = Blocks.LARGE_FERN.defaultBlockState().setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER),
                BUBBLE = Blocks.BUBBLE_COLUMN.defaultBlockState().setValue(BubbleColumnBlock.DRAG_DOWN, false),
                VENT = RiverHeadDecoration.vent().defaultBlockState(),
                ROOTED = Blocks.ROOTED_DIRT.defaultBlockState(), BIG = Blocks.BIG_DRIPLEAF.defaultBlockState();
    }

    private record Blk(int x, int y, int z, BlockState s) {}
    private record Node(double cost, int idx) {}
    /** kind: 0 fern, 1 large fern, 2 small dripleaf (waterlogged, in the shallows), 3 sugar cane (height in {@code y2}), 4 big dripleaf on the damp bank. */
    private record Plant(int kind, int y, int h) {
        int family() {return kind <= 1 ? 0 : kind;}
    }

    private static final class Job {
        final SeepStart.ModelView view;
        final SeepStart.Anchor a;
        final SeepStart.Measures m;
        final SeepStart.Window win;
        final int ax, az, w, s;
        final double ux, uz, vx, vz;
        final long sd;
        final int[] top = new int[N * N], wTop = new int[N * N];
        final boolean[] wet = new boolean[N * N], run = new boolean[N * N], elig = new boolean[N * N];

        Job(SeepStart.ModelView view, SeepStart.Anchor a, SeepStart.Measures m) {
            this.view = view; this.a = a; this.m = m; this.win = m.win;
            ax = a.x(); az = a.z(); w = a.w(); s = idx(ax, az);
            double l = Math.hypot(a.ux(), a.uz());
            ux = l < 1e-9 ? 0 : a.ux() / l; uz = l < 1e-9 ? 0 : a.uz() / l;
            vx = -uz; vz = ux;
            sd = m.seed * 0x9E3779B97F4A7C15L + m.head * 0xBF58476D1CE4E5B9L + 0xB001L;
        }

        int idx(int x, int z) {
            int i = x - ax + O, j = z - az + O;
            return i < 0 || j < 0 || i >= N || j >= N ? -1 : j * N + i;
        }
        int X(int i) {return ax + i % N - O;}
        int Z(int i) {return az + i / N - O;}
        double hd(int i) {return (X(i) - ax) * ux + (Z(i) - az) * uz;}
        /** Smooth value noise in the ANCHOR's frame, so the same ground translated gives the same plan translated. */
        double vn(int salt, int x, int z) {return RiverHeadDecoration.vnoise(sd + salt * 0x632BE59BD9B4E019L, x - ax, z - az);}
        static double hash01(long v) {return RiverMath.unit(7, v, 5, 13);}
        static long ck(int x, int z) {return SeepStart.key(x, z);}

        /** A neighbour that cannot let this cell's water out: ground at or over the surface, the head's own run, or river water at or over it. */
        boolean safe(int n) {
            if (n < 0) return false;
            if (run[n]) return true;
            if (wet[n]) return wTop[n] >= w;
            return top[n] >= w;
        }

        boolean okCell(int i) {
            if (wet[i] || run[i] || top[i] < w || top[i] > w + 2) return false;
            if (Math.abs(X(i) - ax) > R || Math.abs(Z(i) - az) > R || hd(i) < -1.0) return false;
            for (var d : D4) if (!safe(idx(X(i) + d[0], Z(i) + d[1]))) return false;
            return true;
        }

        /** The revert's key: the distance from a centre 3.5 blocks headward of the anchor, so the pool grows as a disc round it. */
        double disc(int i) {return Math.hypot(X(i) - (ax + 3.5 * ux), Z(i) - (az + 3.5 * uz));}

        /** The growth key of cell {@code b} (lower grows first): a distance from a point 2 blocks headward of the anchor (dearer across the heading than
         *  along it), smooth value noise of 3-block scale (the lobes), the height over the surface, and a thin-spur term (a cell that touches only one pool
         *  cell is dear, a notch that touches three is cheap), so the pool fills out instead of running round the ground as a thin ring. */
        double key(int b, boolean[] in, double amp, double across, int salt) {
            if (DISC) return disc(b);
            int cnt = 0;
            for (var d : D4) {int n = idx(X(b) + d[0], Z(b) + d[1]); if (n >= 0 && in[n]) cnt++;}
            double h = hd(b) - 2.0, v = (X(b) - ax) * vx + (Z(b) - az) * vz;
            return .32 * Math.hypot(h, v * across) + amp * (vn(3 + 16 * salt, X(b), Z(b)) - .5) * 1.6 + .45 * (top[b] - w) + (cnt <= 1 ? .55 : cnt >= 3 ? -.25 : 0);
        }

        /** The pool: the first {@code target} cells taken from the cheapest frontier cell (connected by construction). */
        List<Integer> grow(List<Integer> seeds, int target, double amp, double across, int salt) {
            var in = new boolean[N * N];
            var pq = new PriorityQueue<Node>(Comparator.comparingDouble(Node::cost).thenComparingInt(Node::idx));
            for (int sI : seeds) pq.add(new Node(key(sI, in, amp, across, salt), sI));
            var out = new ArrayList<Integer>();
            while (!pq.isEmpty() && out.size() < target) {
                int c = pq.poll().idx();
                if (in[c]) continue;
                in[c] = true;
                out.add(c);
                for (var d : D4) {
                    int n = idx(X(c) + d[0], Z(c) + d[1]);
                    if (n >= 0 && !in[n] && elig[n]) pq.add(new Node(key(n, in, amp, across, salt), n));
                }
            }
            return out;
        }

        /** Whether the cells stay one 4-connected body without {@code gone}. */
        boolean connectedWithout(List<Integer> cells, int gone) {
            var rest = new HashSet<Integer>(cells);
            rest.remove(gone);
            if (rest.isEmpty()) return true;
            var q = new ArrayList<Integer>();
            int first = rest.iterator().next();
            q.add(first);
            var seen = new HashSet<Integer>(q);
            for (int qi = 0; qi < q.size(); qi++) {
                int c = q.get(qi);
                for (var d : D4) {int n = idx(X(c) + d[0], Z(c) + d[1]); if (rest.contains(n) && seen.add(n)) q.add(n);}
            }
            return seen.size() == rest.size();
        }

        SeepStart.Outcome run() {
            var g = m.ground;
            if (g.slope() > .35) return SeepStart.Outcome.refuse("STEEP: slope " + g.slope() + " is over .35");
            // only the pool's reach is read: R + 2 round the anchor (a cell beyond it reads as ground below the surface: never pool, never planted)
            for (int i = 0; i < N * N; i++) {
                if (Math.abs(X(i) - ax) > R + 2 || Math.abs(Z(i) - az) > R + 2) {top[i] = Integer.MIN_VALUE / 2; continue;}
                var c = win.col(X(i), Z(i));
                top[i] = c.top(); wet[i] = c.wet(); wTop[i] = c.waterTop();
            }
            for (var rc : a.run()) {int i = idx(rc.x(), rc.z()); if (i >= 0) run[i] = true;}
            for (int i = 0; i < N * N; i++) elig[i] = Math.abs(X(i) - ax) <= R && Math.abs(Z(i) - az) <= R && okCell(i);
            var seeds = new ArrayList<Integer>();
            if (a.channelHead()) {
                // beside the channel head: eligible cells 4-adjacent to the head's own water within 2 blocks
                for (int i = 0; i < N * N; i++) {
                    if (!elig[i] || Math.max(Math.abs(X(i) - ax), Math.abs(Z(i) - az)) > 2) continue;
                    for (var d : D4) {
                        int n = idx(X(i) + d[0], Z(i) + d[1]);
                        if (n >= 0 && wet[n] && wTop[n] >= w && Math.max(Math.abs(X(n) - ax), Math.abs(Z(n) - az)) <= 1) {seeds.add(i); break;}
                    }
                }
            } else {
                elig[s] = true;
                seeds.add(s);
            }
            if (seeds.isEmpty()) return SeepStart.Outcome.refuse("SMALL: no pool ground beside the channel head");
            // the connected supply: eligible cells reachable from the seeds (counted up to twice the largest pool)
            int avail = 0;
            {
                var seen = new HashSet<Integer>(seeds);
                var q = new ArrayList<Integer>(seeds);
                for (int qi = 0; qi < q.size() && avail < 2 * CELLS_HI; qi++) {
                    avail++;
                    int c = q.get(qi);
                    for (var d : D4) {
                        int b = idx(X(c) + d[0], Z(c) + d[1]);
                        if (b >= 0 && elig[b] && seen.add(b)) q.add(b);
                    }
                }
            }
            double mo = g.moisture();
            int target = (int) RiverMath.clamp(Math.round(CELLS_LO + (CELLS_HI - CELLS_LO) * RiverMath.smooth((mo - .4) / .4) * Math.min(1, avail / (double) CELLS_HI)), CELLS_LO, CELLS_HI);
            if (avail < CELLS_LO) return SeepStart.Outcome.refuse("SMALL: only " + avail + " cells of pool ground (needs " + CELLS_LO + ")");

            // ---- the pool: least-cost growth, regrown until the outline is lobed --------------------------------------------------------
            List<Integer> pool = null;
            int tries = 0;
            String last = "";
            for (int t = 0; t < (DISC ? 1 : TRIES.length); t++) {
                var cand = grow(seeds, target, TRIES[t][0], TRIES[t][1], t >= 5 ? t : 0);
                tries = t + 1;
                if (cand.size() < CELLS_LO) return SeepStart.Outcome.refuse("SMALL: pool of " + cand.size() + " cells (needs " + CELLS_LO + ")");
                var inP = new HashSet<Integer>(cand);
                for (int i = 0; i < N * N; i++) {   // fill one-cell inlets and gaps: an eligible cell with three pool neighbours
                    if (inP.contains(i) || !elig[i] || cand.size() >= CELLS_HI) continue;
                    int n = 0;
                    for (var d : D4) if (inP.contains(idx(X(i) + d[0], Z(i) + d[1]))) n++;
                    if (n >= 3) {cand.add(i); inP.add(i);}
                }
                if (DISC) {pool = cand; break;}
                var cells = new HashSet<Long>();
                for (int c : cand) cells.add(ck(X(c), Z(c)));
                double circ = SeepStart.circularity(cells);
                boolean disc = SeepStart.isDisc(cells);
                last = "circularity " + Math.round(circ * 100) / 100.0 + (disc ? " disc" : "");
                if (circ <= .80 && !disc) {pool = cand; break;}
            }
            if (pool == null) {   // the ground itself is round: bite notches into the rim (a bay) until the outline is lobed
                var cand = new ArrayList<>(grow(seeds, target, 1.0, 2.0, 0));
                var in = new HashSet<Integer>(cand);
                for (int bites = 0; bites < 6 && cand.size() > CELLS_LO && pool == null; bites++) {
                    int bestC = -1;
                    double bestV = -1;
                    for (int c : cand) {
                        if (seeds.contains(c)) continue;
                        boolean edge = false;
                        for (var d : D4) {int n = idx(X(c) + d[0], Z(c) + d[1]); if (n < 0 || !in.contains(n)) edge = true;}
                        if (!edge || !connectedWithout(cand, c)) continue;
                        double v = vn(12 + bites, X(c), Z(c));
                        if (v > bestV) {bestV = v; bestC = c;}
                    }
                    if (bestC < 0) break;
                    cand.remove(Integer.valueOf(bestC)); in.remove(bestC);
                    var cells = new HashSet<Long>();
                    for (int c : cand) cells.add(ck(X(c), Z(c)));
                    if (SeepStart.circularity(cells) <= .80 && !SeepStart.isDisc(cells)) pool = cand;
                }
            }
            if (pool == null) return SeepStart.Outcome.refuse("SHAPE: " + last + " after " + tries + " tries");
            Collections.sort(pool);
            int nP = pool.size();
            var inPool = new boolean[N * N];
            for (int c : pool) inPool[c] = true;

            // ---- shore distance: 1 at a cell with a 4-neighbour outside the pool, growing inward ---------------------------------------
            int[] shore = new int[N * N];
            java.util.Arrays.fill(shore, 99);
            var q = new ArrayList<Integer>();
            for (int c : pool) {
                for (var d : D4) {
                    int n = idx(X(c) + d[0], Z(c) + d[1]);
                    if (n < 0 || !inPool[n]) {shore[c] = 1; q.add(c); break;}
                }
            }
            for (int qi = 0; qi < q.size(); qi++) {
                int c = q.get(qi);
                for (var d : D4) {
                    int n = idx(X(c) + d[0], Z(c) + d[1]);
                    if (n >= 0 && inPool[n] && shore[n] > shore[c] + 1) {shore[n] = shore[c] + 1; q.add(n);}
                }
            }
            int shoreCells = 0;
            for (int c : pool) if (shore[c] == 1) shoreCells++;

            // ---- vents: the deepest cells, farthest from the shore, at least 3 apart (Chebyshev) ----------------------------------------
            int nV = 1 + (nP >= 14 ? 1 : 0) + (nP >= 20 ? 1 : 0);   // SV-8f: more vents, so a pool shows its bubbling from range
            var cand = new ArrayList<>(pool);
            cand.sort(Comparator.<Integer>comparingInt(c -> -shore[c]).thenComparingDouble(c -> -vn(4, X(c), Z(c))).thenComparingInt(c -> c));
            var vents = new ArrayList<Integer>();
            for (int c : cand) {
                if (vents.size() >= nV) break;
                boolean ok = true;
                for (int o : vents) if (Math.max(Math.abs(X(o) - X(c)), Math.abs(Z(o) - Z(c))) < 3) {ok = false; break;}
                if (ok) vents.add(c);
            }
            var ventSet = new HashSet<>(vents);

            // ---- rings: 4-distance from the pool over the dry ground ------------------------------------------------------------------
            int[] ring = new int[N * N];
            java.util.Arrays.fill(ring, 99);
            var rq = new ArrayList<Integer>();
            for (int c : pool) {ring[c] = 0; rq.add(c);}
            for (int qi = 0; qi < rq.size(); qi++) {
                int c = rq.get(qi);
                if (ring[c] >= 5) continue;
                for (var d : D4) {
                    int n = idx(X(c) + d[0], Z(c) + d[1]);
                    if (n >= 0 && ring[n] == 99 && !wet[n] && !run[n]) {ring[n] = ring[c] + 1; rq.add(n);}
                }
            }

            // ---- blocks -----------------------------------------------------------------------------------------------------------------
            var cuts = new LinkedHashMap<Long, Blk>();
            var blocks = new LinkedHashMap<Long, Blk>();
            // the floor: mud, with patches of moss (smooth noise); the vent is the floor under a bubble column
            for (int c : pool) {
                int x = X(c), z = Z(c);
                for (int y = w + 1; y <= top[c] + 2; y++) cuts.put(SeepStart.key3(x, y, z), new Blk(x, y, z, null));
                int fy = ventSet.contains(c) ? w - 3 : shore[c] == 1 ? w - 1 : w - 2;
                boolean moss = vn(10, x, z) > .58;
                blocks.put(SeepStart.key3(x, fy, z), new Blk(x, fy, z, ventSet.contains(c) ? B.VENT : moss ? B.MOSS : B.MUD));
            }
            // the damp margin: bands by distance from the pool, never per block
            for (int i = 0; i < N * N; i++) {
                if (inPool[i] || wet[i] || run[i] || i == s) continue;
                int x = X(i), z = Z(i), t = top[i];
                if (ring[i] == 1 && Math.abs(t - w) <= 1) {
                    blocks.put(SeepStart.key3(x, t, z), new Blk(x, t, z, SPECKLE ? (hash01(ck(x, z)) < .5 ? B.MUD : B.MOSS) : B.MUD));
                } else if (ring[i] == 2 && Math.abs(t - w) <= 3) {
                    double n = vn(5, x, z);
                    if (SPECKLE) {
                        if (hash01(ck(x, z) + 1) < .5) blocks.put(SeepStart.key3(x, t, z), new Blk(x, t, z, hash01(ck(x, z)) < .5 ? B.MOSS : B.COARSE));
                    } else if (n > .40) blocks.put(SeepStart.key3(x, t, z), new Blk(x, t, z, B.MOSS));
                    else if (n > .24) blocks.put(SeepStart.key3(x, t, z), new Blk(x, t, z, B.COARSE));
                } else if (!SPECKLE && ring[i] == 3 && Math.abs(t - w) <= 3) {
                    // SV-8f: the damp band is wider (rings 3 and 4 are moss and rooted dirt in patches), so the margin reads from 32 blocks
                    double n = vn(11, x, z);
                    if (n > .50) blocks.put(SeepStart.key3(x, t, z), new Blk(x, t, z, B.MOSS));
                    else if (n > .30) blocks.put(SeepStart.key3(x, t, z), new Blk(x, t, z, B.ROOTED));
                } else if (!SPECKLE && ring[i] == 4 && Math.abs(t - w) <= 4) {
                    double n = vn(12, x, z);
                    if (n > .62) blocks.put(SeepStart.key3(x, t, z), new Blk(x, t, z, B.MOSS));
                    else if (n > .46) blocks.put(SeepStart.key3(x, t, z), new Blk(x, t, z, B.ROOTED));
                } else if (SPECKLE && ring[i] == 1 && hash01(ck(x, z) + 7) < .5) {
                    blocks.put(SeepStart.key3(x, t, z), new Blk(x, t, z, B.MOSS));
                }
            }

            // ---- plants -----------------------------------------------------------------------------------------------------------------
            var plants = new HashMap<Long, Plant>();
            for (int i = 0; i < N * N; i++) {
                if (inPool[i] || wet[i] || run[i] || i == s || ring[i] < 2 || ring[i] > 5 || top[i] < w || top[i] > w + 3) continue;
                int x = X(i), z = Z(i);
                double sc = vn(6, x, z) + (ring[i] == 2 ? .30 : ring[i] == 3 ? .26 : ring[i] == 4 ? .16 : .08);
                if (sc > 1.0) plants.put(ck(x, z), new Plant(1, top[i], 1));
                else if (ring[i] <= 3 && vn(13, x, z) > .60 && sc > .70) plants.put(ck(x, z), new Plant(4, top[i], 1));   // big dripleaf clumps on the damp bank
                else if (sc > .74) plants.put(ck(x, z), new Plant(0, top[i], 1));
            }
            if (m.warm()) {   // sugar cane on ring-1 mud level with the water (the water must touch the base)
                for (int i = 0; i < N * N; i++) {
                    if (ring[i] != 1 || wet[i] || run[i] || top[i] != w) continue;
                    int x = X(i), z = Z(i);
                    if (Math.abs(top[i] - w) > 1 || vn(7, x, z) <= .40) continue;   // ring 1 is mud where the top is within 1 of w
                    plants.put(ck(x, z), new Plant(3, w, 1 + (vn(8, x, z) > .55 ? 1 : 0) + (vn(8, x, z) > .8 ? 1 : 0)));
                }
            }
            // small dripleaf in a clump on the shallow edge water (at most 4)
            {
                var sh = new ArrayList<Integer>();
                for (int c : pool) {
                    if (shore[c] != 1 || ventSet.contains(c)) continue;
                    boolean nearWater = false;   // not beside the creek's own water: keep the outlet open
                    for (var d : D4) {int n = idx(X(c) + d[0], Z(c) + d[1]); if (n >= 0 && (wet[n] || run[n])) nearWater = true;}
                    if (!nearWater && c != s) sh.add(c);
                }
                sh.sort(Comparator.comparingDouble((Integer c) -> -vn(9, X(c), Z(c))).thenComparingInt(c -> c));
                if (!sh.isEmpty()) {
                    int c0 = sh.get(0);
                    var clump = new ArrayList<>(sh);
                    clump.sort(Comparator.comparingDouble((Integer c) -> Math.hypot(X(c) - X(c0), Z(c) - Z(c0))).thenComparingInt(c -> c));
                    if (clump.size() > 4) clump = new ArrayList<>(clump.subList(0, 4));
                    if (clump.size() >= 3) for (int c : clump) plants.put(ck(X(c), Z(c)), new Plant(2, w, 1));
                }
            }
            if (SPECKLE) {
                // the revert: every plant stays, lone or not
            } else filterPlants(plants);
            int dripleaf = 0, cane = 0;
            for (var p : plants.values()) {if (p.kind() == 2) dripleaf++; if (p.kind() == 3) cane++;}
            // moss under every dripleaf and on the floor round it (a patch, so no moss block stands alone), then the block filter
            var dripCols = new HashSet<Long>();
            for (var e : plants.entrySet()) if (e.getValue().kind() == 2) dripCols.add(e.getKey());
            for (int c : pool) {
                boolean near = false;
                for (int dz = -1; dz <= 1 && !near; dz++) for (int dx = -1; dx <= 1; dx++) if (dripCols.contains(ck(X(c) + dx, Z(c) + dz))) {near = true; break;}
                if (!near || ventSet.contains(c)) continue;
                int fy = shore[c] == 1 ? w - 1 : w - 2;
                blocks.put(SeepStart.key3(X(c), fy, Z(c)), new Blk(X(c), fy, Z(c), B.MOSS));
            }
            if (!SPECKLE) filterBlocks(blocks);

            // ---- assemble the plan ------------------------------------------------------------------------------------------------------
            var b = new SeepStart.Builder(a, m, "B", view.wrapSide());
            for (var e : cuts.values()) b.cut(e.x(), e.y(), e.z());
            for (var e : blocks.values()) b.put(e.x(), e.y(), e.z(), e.s());
            for (var e : plants.entrySet()) {
                int x = (int) (e.getKey() >> 32), z = (int) (long) e.getKey();
                var p = e.getValue();
                switch (p.kind()) {
                    case 0 -> b.put(x, p.y() + 1, z, B.FERN);
                    case 1 -> {b.put(x, p.y() + 1, z, B.LARGE_LO); b.put(x, p.y() + 2, z, B.LARGE_UP);}
                    case 2 -> {b.put(x, w, z, B.SMALL_LO_W); b.put(x, w + 1, z, B.SMALL_UP);}
                    case 4 -> b.put(x, p.y() + 1, z, B.BIG);
                    default -> {for (int h = 1; h <= p.h(); h++) b.put(x, p.y() + h, z, B.CANE);}
                }
            }
            for (int c : pool) {
                int x = X(c), z = Z(c);
                if (ventSet.contains(c)) {
                    b.put(x, w - 2, z, B.BUBBLE).put(x, w - 1, z, B.BUBBLE).put(x, w, z, B.BUBBLE);
                    continue;
                }
                int fy = shore[c] == 1 ? w - 1 : w - 2;
                for (int y = fy + 1; y <= w; y++) {
                    if (y == w && dripCols.contains(ck(x, z))) continue;
                    b.water(x, y, z);
                }
            }
            b.run(a);
            var out = b.build(view);
            if (out.plan() == null) return out;
            var vis = SeepStart.visibility(out.plan());
            if (vis.water() < 10 || vis.extent() < 5) return SeepStart.Outcome.refuse("SMALL: visibility extent " + vis.extent() + " water " + vis.water() + " (needs 5 and 10)");
            var cells = new HashSet<Long>();
            for (int c : pool) cells.add(ck(X(c), Z(c)));
            var ventAt = new ArrayList<int[]>();
            for (int v : vents) ventAt.add(new int[]{X(v), Z(v)});
            if (statsOn) STATS.put(out.plan(), new Stats(nP, target, avail, vents.size(), ventAt, shoreCells, dripleaf, cane, tries, cells));
            return out;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------------
    // The no-speckle filters
    // ---------------------------------------------------------------------------------------------------------------------
    static String family(BlockState s) {return s.getBlock().toString();}

    /** Drops every block with fewer than two same-family blocks among its 8 neighbour columns (one block up or down) and no same-family block above or below it. */
    private static void filterBlocks(Map<Long, Blk> blocks) {
        for (int pass = 0; pass < 60; pass++) {
            var byFam = new HashMap<String, Set<Long>>();
            for (var e : blocks.values()) byFam.computeIfAbsent(family(e.s()), k -> new HashSet<>()).add(SeepStart.key3(e.x(), e.y(), e.z()));
            var drop = new ArrayList<Long>();
            for (var en : blocks.entrySet()) {
                var e = en.getValue();
                if (e.s().is(RiverHeadDecoration.vent())) continue;
                var set = byFam.get(family(e.s()));
                if (set.contains(SeepStart.key3(e.x(), e.y() + 1, e.z())) || set.contains(SeepStart.key3(e.x(), e.y() - 1, e.z()))) continue;
                int n = 0;
                for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dz == 0) continue;
                    for (int dy = -1; dy <= 1; dy++) if (set.contains(SeepStart.key3(e.x() + dx, e.y() + dy, e.z() + dz))) {n++; break;}
                }
                if (n < 2) drop.add(en.getKey());
            }
            if (drop.isEmpty()) return;
            drop.forEach(blocks::remove);
        }
    }

    /** Plants come in clumps. Ferns: a column stays only with two same-family columns among its 8 neighbours. Dripleaf and cane stand along a
     *  shore line, so they stay when their 8-connected same-family group has three columns or more. */
    private static void filterPlants(Map<Long, Plant> plants) {
        var seen = new HashSet<Long>();
        for (var en : new ArrayList<>(plants.entrySet())) {
            if (en.getValue().kind() < 2 || en.getValue().kind() == 4 || !seen.add(en.getKey())) continue;   // big dripleaf clumps like ferns (below)
            var group = new ArrayList<Long>();
            group.add(en.getKey());
            for (int gi = 0; gi < group.size(); gi++) {
                int x = (int) (group.get(gi) >> 32), z = (int) (long) group.get(gi);
                for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                    long k = SeepStart.key(x + dx, z + dz);
                    var o = plants.get(k);
                    if (o != null && o.family() == en.getValue().family() && seen.add(k)) group.add(k);
                }
            }
            if (group.size() < 3) group.forEach(plants::remove);
        }
        for (int pass = 0; pass < 60; pass++) {
            var drop = new ArrayList<Long>();
            for (var en : plants.entrySet()) {
                if (en.getValue().kind() >= 2 && en.getValue().kind() != 4) continue;
                int x = (int) (en.getKey() >> 32), z = (int) (long) en.getKey();
                int n = 0;
                for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dz == 0) continue;
                    var o = plants.get(SeepStart.key(x + dx, z + dz));
                    if (o != null && o.family() == en.getValue().family()) n++;
                }
                if (n < 2) drop.add(en.getKey());
            }
            if (drop.isEmpty()) return;
            drop.forEach(plants::remove);
        }
    }
}
