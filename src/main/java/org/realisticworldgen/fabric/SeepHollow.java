package org.realisticworldgen.fabric;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BubbleColumnBlock;
import net.minecraft.world.level.block.MultifaceBlock;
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

/** SV-8b (SPRINGS-VISIBLE 8.3 A). LOOK A, THE MOSSY SEEP HOLLOW. A hollow sapped 3 to 6 blocks back into the slope from the creek's
 *  channel head, a mossy back wall 2 to 4 blocks high, 2 to 4 seep sources in 1-deep wall notches that feed a rivulet and a small pool
 *  at the wall foot, a floor that rises a little away from the water, and a damp rim of moss carpet, ferns and dripleaf.
 *
 *  <p>EVERYTHING COMES FROM THE GROUND. The outline is grown over the model's own columns by least cost (cheap along converging
 *  drainage, dear across a side slope, lobed by smooth value noise), kept to the ground that is no deeper than the wall cap below the
 *  head's water level and no further than the sap distance headward. No radius, no template.
 *
 *  <p>WATER (the SV-8a law). Every water block is a source at the one surface {@code w} of the head. A source stands in a notch of the
 *  wall at that level, in front of it a pool cell, and a rivulet of source cells runs down the cut floor (the parent chain of the
 *  growth) to the channel head. The dry floor beside the water is flush with it ({@code w}) and rises away from it, so every water
 *  cell has water or solid on its four sides and solid below. A 2-deep pocket under the main source holds the spring vent and its
 *  bubble column.
 *
 *  <p>SEAM. The plan reads the model only (the window of the anchor); nothing here reads a canvas. The wall is the column's own
 *  ground (stone is written where the wall stands low, rooted dirt above the contact), the rim fill and the below-fill of
 *  {@link SeepStart#apply} keep every water cell contained.
 *
 *  <p>NO SPECKLE. Terrain blocks are kept only where they have two same-family neighbours (8-neighbourhood, one block up or down) or a
 *  vertical run; plants only in clumps (two same-family neighbour columns). A lone block or plant is dropped. */
final class SeepHollow implements SeepStart.Look {
    private static final int N = SeepStart.WINDOW, O = SeepStart.HALF;
    private static final int[][] D4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    /** RW-S1: today's sizes. Plain statics ONLY so the tools-only candidate sheet can try bigger ones through {@link SeepCandidate#apply};
     *  generation never writes them, so production reads exactly these values. R is the reach from the anchor, MIN_CELLS and MAX_CELLS the floor cells, MIN_WIDTH
     *  the width across the slope, SAP_LO..SAP_HI the sap distance range, WALL_LO..WALL_HI the back wall range, FACE_MIN the wall face blocks, SRC2 and SRC3 the
     *  floor sizes that earn a third and a fourth source. */
    static int R = 12, MAX_CELLS = 64, MIN_CELLS = 18, MIN_WIDTH = 5, SAP_LO = 3, SAP_HI = 6, WALL_LO = 2, WALL_HI = 4, FACE_MIN = 10, SRC2 = 30, SRC3 = 45;

    /** What a built plan measured (tests and tools; the plan itself is the generation result). */
    public record Stats(double sapLimit, int sap, int wallHeight, int floorCells, int sources, int width, int faceBlocks, int water,
                        int lichen, int bigDripleaf, int smallDripleaf, Set<Long> floor) {}
    /** Test and tool bookkeeping only: off in production, so a build takes no lock and keeps no reference. A test or the census turns it on with {@link #recordStats}. */
    private static volatile boolean statsOn;
    private static final Map<SeepStart.Plan, Stats> STATS = Collections.synchronizedMap(new WeakHashMap<>());
    static void recordStats(boolean on) {statsOn = on;}
    static Stats stats(SeepStart.Plan p) {return STATS.get(p);}

    /** Tests only: the two reverts the card's proofs name. DISC grows a radius-4 disc instead of the cost outline; SPECKLE skips the filters and
     *  scatters carpet per column. Never set in generation. */
    static volatile boolean DISC = false, SPECKLE = false;

    @Override public String id() {return "A";}

    @Override public SeepStart.Outcome build(SeepStart.ModelView view, SeepStart.Anchor anchor, SeepStart.Measures m) {
        return new Job(view, anchor, m).run();
    }

    /** Block states, loaded on first use (after the registries). */
    private static final class B {
        static final BlockState STONE = Blocks.STONE.defaultBlockState(), ROOTED = Blocks.ROOTED_DIRT.defaultBlockState(),
                MOSS = Blocks.MOSS_BLOCK.defaultBlockState(), MUD = Blocks.MUD.defaultBlockState(), GRASS = Blocks.GRASS_BLOCK.defaultBlockState(),
                CARPET = Blocks.MOSS_CARPET.defaultBlockState(), FERN = Blocks.FERN.defaultBlockState(),
                BIG = Blocks.BIG_DRIPLEAF.defaultBlockState(), SMALL_LO = Blocks.SMALL_DRIPLEAF.defaultBlockState(),
                SMALL_UP = Blocks.SMALL_DRIPLEAF.defaultBlockState().setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER),
                LARGE_LO = Blocks.LARGE_FERN.defaultBlockState().setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER),
                LARGE_UP = Blocks.LARGE_FERN.defaultBlockState().setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER),
                BUBBLE = Blocks.BUBBLE_COLUMN.defaultBlockState().setValue(BubbleColumnBlock.DRAG_DOWN, false),
                VENT = RiverHeadDecoration.vent().defaultBlockState();
    }

    private record Blk(int x, int y, int z, BlockState s) {}
    private record Cand(int wall, int front, double acc, double hd) {}
    private record Node(double cost, int idx) {}
    /** kind: 0 fern, 1 large fern, 2 moss carpet, 3 big dripleaf, 4 small dripleaf. */
    private record Plant(int kind, int y) {
        int family() {return kind <= 1 ? 0 : kind == 2 ? 1 : 2;}
    }

    private static final class Job {
        final SeepStart.ModelView view;
        final SeepStart.Anchor a;
        final SeepStart.Measures m;
        final SeepStart.Window win;
        final int ax, az, w, s;
        final double ux, uz, vx, vz;
        final long sd;
        final int[] top = new int[N * N];
        final boolean[] wet = new boolean[N * N], run = new boolean[N * N];

        Job(SeepStart.ModelView view, SeepStart.Anchor a, SeepStart.Measures m) {
            this.view = view; this.a = a; this.m = m; this.win = m.win;
            ax = a.x(); az = a.z(); w = a.w(); s = idx(ax, az);
            double l = Math.hypot(a.ux(), a.uz());
            ux = l < 1e-9 ? 0 : a.ux() / l; uz = l < 1e-9 ? 0 : a.uz() / l;
            vx = -uz; vz = ux;
            sd = m.seed * 0x9E3779B97F4A7C15L + m.head * 0xBF58476D1CE4E5B9L + 0xA117L;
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
        static double hash01(long v) {return RiverMath.unit(7, v, 3, 11);}
        static long ck(int x, int z) {return SeepStart.key(x, z);}

        SeepStart.Outcome run() {
            var g = m.ground;
            if (g.h6() < 2) return SeepStart.Outcome.refuse("NOWALL: H(6) " + g.h6() + " is under 2");
            if (ux == 0 && uz == 0) return SeepStart.Outcome.refuse("NOWALL: no upslope heading");
            for (int i = 0; i < N * N; i++) {
                var c = win.col(X(i), Z(i));
                top[i] = c.top(); wet[i] = c.wet();
            }
            for (var rc : a.run()) {int i = idx(rc.x(), rc.z()); if (i >= 0) run[i] = true;}
            double mo = g.moisture();
            double lsD = RiverMath.clamp(SAP_LO + (SAP_HI - SAP_LO) * RiverMath.smooth((mo - .4) / .4), SAP_LO, SAP_HI);
            int hw = (int) RiverMath.clamp(Math.round(m.rise(lsD) + (a.base() - w)), WALL_LO, WALL_HI);
            double gF = g.soil() <= 2 ? .3 : .2;
            int riseCap = Math.min(2, hw - 1);
            int contact = w + (g.soil() <= 2 ? 2 : 1);

            // ---- drainage over the window (D8 accumulation) ------------------------------------------------------------------
            int[] d8 = new int[N * N];
            double[] acc = new double[N * N];
            Integer[] ord = new Integer[N * N];
            for (int c = 0; c < N * N; c++) {
                ord[c] = c; d8[c] = -1;
                double best = 0;
                for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                    int n = idx(X(c) + dx, Z(c) + dz);
                    if ((dx == 0 && dz == 0) || n < 0) continue;
                    double drop = (top[c] - top[n]) / Math.hypot(dx, dz);
                    if (drop > best) {best = drop; d8[c] = n;}
                }
            }
            java.util.Arrays.sort(ord, (p, q) -> top[p] != top[q] ? Integer.compare(top[q], top[p]) : Integer.compare(p, q));
            for (int c : ord) {acc[c] += 1; if (d8[c] >= 0) acc[d8[c]] += acc[c];}

            // ---- the hollow: least cost growth from the anchor -----------------------------------------------------------------
            double budget = 2 * lsD + 5;
            double[] cost = new double[N * N];
            java.util.Arrays.fill(cost, Double.MAX_VALUE);
            int[] steps = new int[N * N], par = new int[N * N];
            java.util.Arrays.fill(par, -1);
            boolean[] done = new boolean[N * N], inH = new boolean[N * N];
            var pq = new PriorityQueue<Node>(Comparator.comparingDouble(Node::cost).thenComparingInt(Node::idx));
            cost[s] = 0;
            pq.add(new Node(0, s));
            var hl = new ArrayList<Integer>();
            while (!pq.isEmpty() && hl.size() < MAX_CELLS) {
                var nd = pq.poll();
                int c = nd.idx();
                if (done[c]) continue;
                done[c] = true;
                if (c != s || !a.channelHead()) {inH[c] = true; hl.add(c);}
                for (var d : D4) {
                    int b = idx(X(c) + d[0], Z(c) + d[1]);
                    if (b < 0 || done[b]) continue;
                    int bx = X(b), bz = Z(b);
                    if (Math.abs(bx - ax) > R || Math.abs(bz - az) > R || (!DISC && (wet[b] || run[b]))) continue;
                    if (!DISC && (top[b] < w || top[b] - w > hw)) continue;
                    if (DISC) {
                        if (Math.hypot(bx - ax, bz - az) > 4.5) continue;   // a stamped template: the same disc everywhere
                        cost[b] = cost[c] + 1; steps[b] = steps[c] + 1; par[b] = c;
                        pq.add(new Node(cost[b], b));
                        continue;
                    }
                    double h = hd(b);
                    double lim = Math.min(SAP_HI + .49, lsD + (vn(1, bx, bz) - .5) * 2.0);
                    if (h < -1.0 || h > lim) continue;
                    double conv = Math.min(1, Math.log(acc[b]) / Math.log(12));
                    double cb = cost[c] + 1 + .9 * (1 - conv) + 1.5 * vn(2, bx, bz);
                    if (cb > budget || cb >= cost[b]) continue;
                    cost[b] = cb; steps[b] = steps[c] + 1; par[b] = c;
                    pq.add(new Node(cb, b));
                }
            }
            Collections.sort(hl);
            int nH = hl.size();
            if (nH < MIN_CELLS) return SeepStart.Outcome.refuse("SMALL: hollow of " + nH + " floor cells (needs " + MIN_CELLS + ")");
            double vmin = 1e9, vmax = -1e9;
            int sap = 0;
            for (int c : hl) {
                double v = (X(c) - ax) * vx + (Z(c) - az) * vz;
                vmin = Math.min(vmin, v); vmax = Math.max(vmax, v);
                sap = Math.max(sap, (int) Math.round(hd(c)));
            }
            int width = (int) Math.round(vmax - vmin) + 1;
            if (width < MIN_WIDTH) return SeepStart.Outcome.refuse("SMALL: hollow " + width + " wide across the slope (needs " + MIN_WIDTH + ")");

            // ---- sources: wall columns of greatest drainage -------------------------------------------------------------------
            var cands = new HashMap<Integer, Cand>();
            for (int c : hl) for (var d : D4) {
                int t = idx(X(c) + d[0], Z(c) + d[1]);
                if (t < 0 || inH[t] || wet[t] || run[t] || t == s || top[t] < w + 2) continue;
                var old = cands.get(t);
                if (old == null || cost[c] < cost[old.front()]) cands.put(t, new Cand(t, c, acc[t], hd(t)));
            }
            var order = new ArrayList<>(cands.values());
            order.sort(Comparator.<Cand>comparingDouble(c -> -c.acc()).thenComparingDouble(c -> -c.hd()).thenComparingInt(Cand::wall));
            int nSrc = 2 + (nH >= SRC2 ? 1 : 0) + (nH >= SRC3 ? 1 : 0);
            var src = new ArrayList<Cand>();
            for (int spacing = 3; spacing >= 2 && src.size() < nSrc; spacing--) {
                for (var cd : order) {
                    if (src.size() >= nSrc) break;
                    boolean ok = true;
                    for (var o : src) {
                        if (o.wall() == cd.wall() || o.front() == cd.front()
                                || Math.abs(X(o.wall()) - X(cd.wall())) + Math.abs(Z(o.wall()) - Z(cd.wall())) < spacing) {ok = false; break;}
                    }
                    if (ok) src.add(cd);
                }
            }
            if (src.size() < 2) return SeepStart.Outcome.refuse("SMALL: only " + src.size() + " seep sources fit (needs 2)");

            // ---- water: the rivulets (parent chains), a pool at each wall foot -----------------------------------------------------
            boolean[] isW = new boolean[N * N];
            for (var cd : src) {
                for (int c = cd.front(); c >= 0; c = par[c]) if (inH[c]) isW[c] = true;
                for (var d : D4) {
                    int n = idx(X(cd.front()) + d[0], Z(cd.front()) + d[1]);
                    if (n >= 0 && inH[n] && vn(3, X(n), Z(n)) > .42) isW[n] = true;
                }
            }
            for (var cd : src) {   // a second, ragged ring joined to the pool
                for (int c : hl) {
                    if (isW[c] || Math.abs(X(c) - X(cd.front())) + Math.abs(Z(c) - Z(cd.front())) > 2 || vn(4, X(c), Z(c)) <= .8) continue;
                    for (var d : D4) {int n = idx(X(c) + d[0], Z(c) + d[1]); if (n >= 0 && isW[n]) {isW[c] = true; break;}}
                }
            }
            // distance to water over the hollow, 1 beside water
            int[] dW = new int[N * N];
            java.util.Arrays.fill(dW, 99);
            var q = new ArrayList<Integer>();
            for (int c : hl) {
                if (isW[c]) {dW[c] = 0; q.add(c); continue;}
                for (var d : D4) {
                    int n = idx(X(c) + d[0], Z(c) + d[1]);
                    if (n >= 0 && !inH[n] && (wet[n] || run[n])) {dW[c] = 1; break;}
                }
                if (dW[c] == 1) q.add(c);
            }
            for (int qi = 0; qi < q.size(); qi++) {
                int c = q.get(qi);
                for (var d : D4) {
                    int n = idx(X(c) + d[0], Z(c) + d[1]);
                    if (n >= 0 && inH[n] && dW[n] > dW[c] + 1) {dW[n] = dW[c] + 1; q.add(n);}
                }
            }
            int[] fy = new int[N * N];
            for (int c : hl) fy[c] = isW[c] ? w : Math.min(top[c], w + Math.min(riseCap, Math.min((int) Math.floor(gF * steps[c]), dW[c] - 1)));

            // ---- the back wall: columns beside the floor that stand higher than it ---------------------------------------------
            int[] lf = new int[N * N], topNew = new int[N * N];
            boolean[] wall = new boolean[N * N];
            var wallList = new ArrayList<Integer>();
            int faceBlocks = 0, wallH = 0;
            for (int t = 0; t < N * N; t++) {
                if (inH[t] || wet[t] || run[t] || t == s) continue;
                int low = Integer.MAX_VALUE;
                for (var d : D4) {int n = idx(X(t) + d[0], Z(t) + d[1]); if (n >= 0 && inH[n]) low = Math.min(low, fy[n]);}
                if (low == Integer.MAX_VALUE || top[t] <= low) continue;
                wall[t] = true; lf[t] = low; topNew[t] = Math.min(top[t], low + hw);
                wallList.add(t);
                faceBlocks += topNew[t] - low;
                wallH = Math.max(wallH, topNew[t] - low);
            }
            if (wallH < WALL_LO || faceBlocks < FACE_MIN) return SeepStart.Outcome.refuse("SMALL: back wall " + wallH + " high, " + faceBlocks + " face blocks (needs " + WALL_LO + " and " + FACE_MIN + ")");

            // ---- blocks -----------------------------------------------------------------------------------------------------
            var cuts = new LinkedHashMap<Long, Blk>();
            var blocks = new LinkedHashMap<Long, Blk>();
            var waterCells = new ArrayList<int[]>();
            for (int c : hl) {
                int x = X(c), z = Z(c);
                if (isW[c]) {
                    waterCells.add(new int[]{x, w, z});
                    for (int y = w + 1; y <= top[c] + 2; y++) cuts.put(SeepStart.key3(x, y, z), new Blk(x, y, z, null));
                } else {
                    blocks.put(SeepStart.key3(x, fy[c], z), new Blk(x, fy[c], z, dW[c] == 1 ? B.MUD : B.MOSS));
                    for (int y = fy[c] + 1; y <= top[c] + 2; y++) cuts.put(SeepStart.key3(x, y, z), new Blk(x, y, z, null));
                }
            }
            for (int t : wallList) {
                int x = X(t), z = Z(t);
                for (int y = lf[t]; y < topNew[t]; y++) blocks.put(SeepStart.key3(x, y, z), new Blk(x, y, z, y <= contact ? B.STONE : B.ROOTED));
                if (topNew[t] < top[t]) {
                    blocks.put(SeepStart.key3(x, topNew[t], z), new Blk(x, topNew[t], z, B.GRASS));
                    for (int y = topNew[t] + 1; y <= top[t] + 2; y++) cuts.put(SeepStart.key3(x, y, z), new Blk(x, y, z, null));
                }
            }
            // moss on the wall: the lip over each source, streaks beside the sources and along the wet foot (vertical runs of 2 and more)
            var srcWall = new HashSet<Integer>();
            for (var cd : src) srcWall.add(cd.wall());
            for (var cd : src) {
                int t = cd.wall();
                blocks.put(SeepStart.key3(X(t), w + 1, Z(t)), new Blk(X(t), w + 1, Z(t), B.MOSS));
                if (topNew[t] >= w + 3) blocks.put(SeepStart.key3(X(t), w + 2, Z(t)), new Blk(X(t), w + 2, Z(t), B.MOSS));
                for (var d : D4) {
                    int n = idx(X(t) + d[0], Z(t) + d[1]);
                    if (n >= 0 && wall[n] && !srcWall.contains(n) && topNew[n] >= w + 2) blocks.put(SeepStart.key3(X(n), w + 1, Z(n)), new Blk(X(n), w + 1, Z(n), B.MOSS));
                }
            }
            for (int t : wallList) {
                if (srcWall.contains(t) || topNew[t] - 1 < lf[t] + 1) continue;
                boolean near = false;
                for (var cd : src) if (Math.max(Math.abs(X(t) - X(cd.wall())), Math.abs(Z(t) - Z(cd.wall()))) <= 2) near = true;
                for (var d : D4) {int n = idx(X(t) + d[0], Z(t) + d[1]); if (n >= 0 && isW[n]) near = true;}
                if (vn(5, X(t), Z(t)) <= (near ? .36 : .56)) continue;   // streaks: dense at the wet foot and round the sources, patchy up the rest of the face
                for (int y = lf[t]; y <= Math.min(topNew[t] - 1, lf[t] + 2); y++) blocks.put(SeepStart.key3(X(t), y, Z(t)), new Blk(X(t), y, Z(t), B.MOSS));
            }
            int lichen = 0;
            for (var cd : src) {
                int t = cd.wall(), f = cd.front();
                if (lichen >= 3 || topNew[t] < w + 3 || lichen + 2 > 3) continue;
                Direction dir = X(t) > X(f) ? Direction.EAST : X(t) < X(f) ? Direction.WEST : Z(t) > Z(f) ? Direction.SOUTH : Direction.NORTH;
                var li = Blocks.GLOW_LICHEN.defaultBlockState().setValue(MultifaceBlock.getFaceProperty(dir), true);
                for (int y = w + 2; y <= w + 3; y++) blocks.put(SeepStart.key3(X(f), y, Z(f)), new Blk(X(f), y, Z(f), li));
                lichen += 2;
            }
            // wall notches are not terrain blocks
            for (var cd : src) blocks.remove(SeepStart.key3(X(cd.wall()), w, Z(cd.wall())));
            if (!SPECKLE) filterBlocks(blocks);

            // ---- plants ------------------------------------------------------------------------------------------------------
            var plants = new HashMap<Long, Plant>();
            var taken = new HashSet<Long>();
            for (var cd : src) {taken.add(ck(X(cd.wall()), Z(cd.wall()))); }
            for (var e : blocks.values()) if (e.s().getBlock() == Blocks.GLOW_LICHEN) taken.add(ck(e.x(), e.z()));
            // the rim behind the wall (4-distance 1 and 2 from the wall columns)
            var rim = new HashMap<Integer, Integer>();   // idx -> surface y
            for (int t : wallList) for (int dz = -2; dz <= 2; dz++) for (int dx = -2; dx <= 2; dx++) {
                if (Math.abs(dx) + Math.abs(dz) == 0 || Math.abs(dx) + Math.abs(dz) > 2) continue;
                int u = idx(X(t) + dx, Z(t) + dz);
                if (u < 0 || inH[u] || wall[u] || wet[u] || run[u] || u == s || top[u] < w + 2 || rim.containsKey(u)) continue;
                rim.put(u, top[u]);
            }
            var fernCand = new HashMap<Integer, double[]>();   // idx -> {surface y, weight}
            for (int t : wallList) if (!taken.contains(ck(X(t), Z(t)))) fernCand.put(t, new double[]{topNew[t], .32});
            for (var e : rim.entrySet()) if (!taken.contains(ck(X(e.getKey()), Z(e.getKey())))) fernCand.put(e.getKey(), new double[]{e.getValue(), .20});
            for (int c : hl) if (!isW[c] && dW[c] >= 3) fernCand.put(c, new double[]{fy[c], .12});
            for (var e : fernCand.entrySet()) {
                int c = e.getKey(), x = X(c), z = Z(c);
                double sc = vn(6, x, z) + e.getValue()[1];
                int y = (int) e.getValue()[0];
                if (sc > 1.18) plants.put(ck(x, z), new Plant(1, y));
                else if (sc > .92) plants.put(ck(x, z), new Plant(0, y));
            }
            for (var e : fernCand.entrySet()) {   // moss carpet on the damp lip: wall tops and the rim behind them
                int c = e.getKey(), x = X(c), z = Z(c);
                if (plants.containsKey(ck(x, z)) || inH[c] || vn(7, x, z) <= .42) continue;
                plants.put(ck(x, z), new Plant(2, (int) e.getValue()[0]));
            }
            // dripleaf in a clump on the moss floor near the main pool
            int bigN = 0, smallN = 0;
            {
                int f0 = src.get(0).front();
                var dc = new ArrayList<Integer>();
                for (int c : hl) if (!isW[c] && dW[c] >= 2 && dW[c] <= 3 && Math.abs(X(c) - X(f0)) + Math.abs(Z(c) - Z(f0)) <= 6) dc.add(c);
                dc.sort(Comparator.comparingDouble((Integer c) -> -vn(8, X(c), Z(c))).thenComparingInt(c -> c));
                if (!dc.isEmpty()) {   // a compact clump: the 6 floor cells nearest the best one
                    int c0 = dc.get(0);
                    var clump = new ArrayList<>(dc);
                    clump.sort(Comparator.comparingDouble((Integer c) -> Math.hypot(X(c) - X(c0), Z(c) - Z(c0))).thenComparingInt(c -> c));
                    if (clump.size() > 6) clump = new ArrayList<>(clump.subList(0, 6));
                    if (clump.size() >= 3) for (int c : clump) {
                        boolean big = bigN < 2 && (clump.indexOf(c) % 3 != 1);
                        if (big) bigN++; else smallN++;
                        plants.put(ck(X(c), Z(c)), new Plant(big ? 3 : 4, fy[c]));
                    }
                }
            }
            if (SPECKLE) {
                plants.clear();
                for (var e : fernCand.entrySet()) if (hash01(e.getKey()) < .5 && !inH[e.getKey()]) plants.put(ck(X(e.getKey()), Z(e.getKey())), new Plant(2, (int) e.getValue()[0]));
            } else filterPlants(plants);
            bigN = 0; smallN = 0;
            for (var p : plants.values()) {if (p.kind() == 3) bigN++; if (p.kind() == 4) smallN++;}

            // ---- assemble the plan -----------------------------------------------------------------------------------------------
            var b = new SeepStart.Builder(a, m, "A", view.wrapSide());
            for (var e : cuts.values()) b.cut(e.x(), e.y(), e.z());
            for (var e : blocks.values()) b.put(e.x(), e.y(), e.z(), e.s());
            for (var e : plants.entrySet()) {
                int x = (int) (e.getKey() >> 32), z = (int) (long) e.getKey();
                var p = e.getValue();
                switch (p.kind()) {
                    case 0 -> b.put(x, p.y() + 1, z, B.FERN);
                    case 1 -> {b.put(x, p.y() + 1, z, B.LARGE_LO); b.put(x, p.y() + 2, z, B.LARGE_UP);}
                    case 2 -> b.put(x, p.y() + 1, z, B.CARPET);
                    case 3 -> b.put(x, p.y() + 1, z, B.BIG);
                    default -> {b.put(x, p.y() + 1, z, B.SMALL_LO); b.put(x, p.y() + 2, z, B.SMALL_UP);}
                }
            }
            for (var wc : waterCells) b.water(wc[0], wc[1], wc[2]);
            for (var cd : src) b.water(X(cd.wall()), w, Z(cd.wall()));
            int mt = src.get(0).wall();
            b.put(X(mt), w - 2, Z(mt), B.VENT).put(X(mt), w - 1, Z(mt), B.BUBBLE).put(X(mt), w, Z(mt), B.BUBBLE);
            b.run(a);
            var out = b.build(view);
            if (out.plan() == null) return out;
            var vis = SeepStart.visibility(out.plan());
            if (vis.extent() < 6 || vis.relief() < 2) return SeepStart.Outcome.refuse("SMALL: visibility extent " + vis.extent() + " relief " + vis.relief() + " (needs 6 and 2)");
            var floor = new HashSet<Long>();
            for (int c : hl) floor.add(ck(X(c), Z(c)));
            if (statsOn) STATS.put(out.plan(), new Stats(lsD, sap, wallH, nH, src.size(), width, faceBlocks, waterCells.size() + src.size(), lichen, bigN, smallN, floor));
            return out;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------------
    // The no-speckle filters
    // ---------------------------------------------------------------------------------------------------------------------
    static String family(BlockState s) {
        var bl = s.getBlock();
        if (bl == Blocks.GLOW_LICHEN) return "lichen";
        if (bl == Blocks.MOSS_BLOCK) return "moss";
        if (bl == Blocks.MUD) return "mud";
        if (bl == Blocks.ROOTED_DIRT) return "rooted";
        if (bl == Blocks.STONE) return "stone";
        if (bl == Blocks.GRASS_BLOCK) return "grass";
        return bl.toString();
    }

    /** Drops every block with fewer than two same-family blocks among its 8 neighbour columns (one block up or down) and no same-family block above or below it. */
    private static void filterBlocks(Map<Long, Blk> blocks) {
        for (int pass = 0; pass < 60; pass++) {
            var byFam = new HashMap<String, Set<Long>>();
            for (var e : blocks.values()) byFam.computeIfAbsent(family(e.s()), k -> new HashSet<>()).add(SeepStart.key3(e.x(), e.y(), e.z()));
            var drop = new ArrayList<Long>();
            for (var en : blocks.entrySet()) {
                var e = en.getValue();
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

    /** Plants come in clumps: a column stays only with two same-family columns among its 8 neighbours. */
    private static void filterPlants(Map<Long, Plant> plants) {
        for (int pass = 0; pass < 60; pass++) {
            var drop = new ArrayList<Long>();
            for (var en : plants.entrySet()) {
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
