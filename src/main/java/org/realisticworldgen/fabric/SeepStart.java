package org.realisticworldgen.fabric;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluids;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverNetwork;
import org.realisticworldgen.planet.riverform.RiverMath;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** SV-8a (SPRINGS-VISIBLE 8). THE SEEP START: which humid runoff head gets a visible start, where its anchor is, which of three looks
 *  its own ground suits, the plan of blocks the look returns, the water law that plan must keep, the seam law that lets chunks apply it,
 *  and the measure of whether it reads from 32 blocks. The three looks themselves ({@code SeepFace} C, {@code SeepBasin} B,
 *  {@code SeepHollow} A) are separate classes; this card ships them as stubs, so no block is written in a world.
 *
 *  <p>WATER LAW (javap of {@code FlowingFluid} 26.3, recorded in the SV-8a commit). {@code spread} sends a source's water down
 *  when the cell below can hold water (it becomes falling water, level 8) and otherwise {@code spreadToSides}: every horizontal
 *  neighbour at the source's own y that can hold water (air, plants) gets flowing water, whatever stands under it. So a source is
 *  still only if all four of its neighbours at its y are water or solid, and nothing it can fall into stands under it. No step
 *  construct between two surfaces is still (the cell above the lower surface is air beside the upper source), so a run keeps ONE
 *  surface and a groove of at most 2, and a run that cannot is refused (RUN). A fall is a column of cells with solid sides: its
 *  top is a source, the cells below are falling water (level 8), its foot stands in the pool. The checker treats a falling cell as
 *  any water cell: sides water or solid, below water or solid.
 *
 *  <p>SEAM LAW. The plan is built once from the model only (never the canvas); a chunk applies only its own 16 x 16 columns of it. A
 *  column's result reads only that column (its own stone below its soil, a log in its cut range, a structure box over it), so
 *  every chunk order gives the same blocks. */
public final class SeepStart {
    private SeepStart() {}

    public static final int WINDOW = 33, HALF = 16, RUN_MAX = 16, MAX_PLACEMENTS = 3000;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final double COS35 = Math.cos(Math.toRadians(35));

    public enum Reason {CLASS, LOOK, ARID, COLD, LOW, LAKE, EDGE, GROUND, RUN, FIT, NONE}

    /** One model column as the plan reads it. {@code top} is the top solid block (the bed under water), {@code waterTop} the surface y of
     *  water standing over it (or {@link #NO_WATER}), {@code riverWater} the sampler's river water (NaN off every river). */
    public record Col(int top, int waterTop, double riverWater, double wetland) {
        public static final int NO_WATER = Integer.MIN_VALUE;
        public boolean river() {return Double.isFinite(riverWater);}
        public boolean wet() {return waterTop != NO_WATER;}
    }

    /** The planet model as the plan sees it: pure, chunk independent. */
    public interface ModelView {
        Col column(int x, int z);
        double soilDepth(int x, int z);
        double surfaceSlope(int x, int z);
        int sea();
        /** Half the side of a BOUNDED world (a cube reports 1, so every anchor is near its edge); 0 when not bounded. */
        default int boundedHalf() {return 0;}
        /** The side of a WRAPPED world in blocks; 0 when not wrapped. */
        default int wrapSide() {return 0;}
    }

    /** {@code model.column} read through the topology. On a WRAPPED planet every coordinate is first folded into the planet's own
     *  square (SV-8a checked that the sampler does not fold {@code column(x + side, z)} itself; see the commit), so a plan standing
     *  beyond the seam reads the same ground as its copy. */
    public static ModelView view(PlanetModel model) {
        var cfg = model.config;
        final int side = cfg.side(), sea = cfg.seaLevel();
        final boolean wrapped = cfg.topology() == PlanetConfig.Topology.WRAPPED;
        final int bounded = cfg.topology() == PlanetConfig.Topology.BOUNDED ? side / 2 : cfg.topology() == PlanetConfig.Topology.CUBE ? 1 : 0;
        return new ModelView() {
            int fold(int v) {return wrapped ? Math.floorMod(v + side / 2, side) - side / 2 : v;}
            @Override public Col column(int x, int z) {
                var s = model.column(fold(x), fold(z));
                boolean wet = Double.isFinite(s.water()) && Math.floor(s.water()) > Math.floor(s.height());
                return new Col(wet ? (int) Math.floor(s.height()) : s.top(sea), wet ? (int) Math.floor(s.water()) : Col.NO_WATER,
                        s.riverWater(), s.wetland());
            }
            @Override public double soilDepth(int x, int z) {return model.soilDepth(fold(x), fold(z));}
            @Override public double surfaceSlope(int x, int z) {return model.surfaceSlope(fold(x), fold(z));}
            @Override public int sea() {return sea;}
            @Override public int boundedHalf() {return bounded;}
            @Override public int wrapSide() {return wrapped ? side : 0;}
        };
    }

    // ---------------------------------------------------------------------------------------------------------------------
    // The window and the anchor
    // ---------------------------------------------------------------------------------------------------------------------
    /** The 33 x 33 model columns round an anchor, read once each. {@code reads()} counts the model calls (the cost gate). */
    public static final class Window {
        private final ModelView view;
        public final int cx, cz;
        private final Col[] cols = new Col[WINDOW * WINDOW];
        private int reads;
        public Window(ModelView view, int cx, int cz) {this.view = view; this.cx = cx; this.cz = cz;}
        public Col col(int x, int z) {
            int i = x - cx + HALF, j = z - cz + HALF;
            if (i < 0 || i >= WINDOW || j < 0 || j >= WINDOW) {reads++; return view.column(x, z);}
            int k = j * WINDOW + i;
            var c = cols[k];
            if (c == null) {c = cols[k] = view.column(x, z); reads++;}
            return c;
        }
        public int top(int x, int z) {return col(x, z).top();}
        public int reads() {return reads;}
    }

    /** The model view of ONE evaluation: every column, soil depth and slope is read from the model at most once (a repeat is a map hit) and
     *  every real read is counted, so the cost cap (33 x 33 columns plus a few soil and slope reads) holds for the anchor, the ground,
     *  the looks and the plan's closing rim alike. Not thread safe: one per evaluation. */
    static class Counted implements ModelView {
        final ModelView v;
        private final HashMap<Long, Col> cols = new HashMap<>();
        private final HashMap<Long, Double> soils = new HashMap<>(), slopes = new HashMap<>();
        int colReads, soilReads, slopeReads;
        Counted(ModelView v) {this.v = v;}
        @Override public Col column(int x, int z) {
            long k = key(x, z);
            var c = cols.get(k);
            if (c == null) {c = v.column(x, z); cols.put(k, c); colReads++;}
            return c;
        }
        @Override public double soilDepth(int x, int z) {
            long k = key(x, z);
            var d = soils.get(k);
            if (d == null) {d = v.soilDepth(x, z); soils.put(k, d); soilReads++;}
            return d;
        }
        @Override public double surfaceSlope(int x, int z) {
            long k = key(x, z);
            var d = slopes.get(k);
            if (d == null) {d = v.surfaceSlope(x, z); slopes.put(k, d); slopeReads++;}
            return d;
        }
        @Override public int sea() {return v.sea();}
        @Override public int boundedHalf() {return v.boundedHalf();}
        @Override public int wrapSide() {return v.wrapSide();}
        int reads() {return colReads + soilReads + slopeReads;}
    }
    /** The counting view that also answers the stone of a column when the model view can (the face's moss streaks). */
    static final class CountedStone extends Counted implements SeepFace.StoneView {
        CountedStone(SeepFace.StoneView v) {super(v);}
        @Override public BlockState stone(int x, int y, int z) {return ((SeepFace.StoneView) v).stone(x, y, z);}
    }
    static Counted counting(ModelView v) {return v instanceof SeepFace.StoneView sv ? new CountedStone(sv) : new Counted(v);}

    /** One column of a run: its water surface {@code y} and the model's ground {@code top} there. */
    public record RunCell(int x, int z, int y, int top) {}

    /** Where the start is anchored. {@code base} is the level the ground is measured from (the water surface at a channel head, the ground
     *  top on a dry line); {@code w} the water surface every look and run of this head keeps. {@code runFail} is non-null when the run to the
     *  model's river water cannot be made (reason RUN). */
    public record Anchor(int x, int z, int index, boolean channelHead, double ux, double uz, int g0, int w, int base, List<RunCell> run, String runFail) {}

    /** The ground at an anchor (SV-8.2), measured from the model only. */
    public record Ground(double soil, double rock, double slope, double h6, double moisture, double wetland, int bCells, int face) {
        /** A ground whose rock-face affordance is not measured ({@code face} -1): the first selection law (the sector rise {@code h6} and the slope) applies. */
        public Ground(double soil, double rock, double slope, double h6, double moisture, double wetland, int bCells) {this(soil, rock, slope, h6, moisture, wetland, bCells, -1);}
    }

    /** What a look is given besides the anchor: the window, the ground, the head's climate and its identity. */
    public static final class Measures {
        public final Window win;
        public final Anchor anchor;
        public final Ground ground;
        public final double temperature;
        public final long seed;
        public final int head;
        Measures(Window win, Anchor anchor, Ground ground, double temperature, long seed, int head) {
            this.win = win; this.anchor = anchor; this.ground = ground; this.temperature = temperature; this.seed = seed; this.head = head;
        }
        public boolean warm() {return temperature >= .55;}
        /** H(d): the largest rise over the anchor's base inside the upslope sector (within 35 degrees of the heading) at distance up to d. */
        public double rise(double d) {
            int r = (int) Math.ceil(d);
            double best = 0;
            for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
                double dist = Math.hypot(dx, dz);
                if (dist < 1 || dist > d || (dx * anchor.ux() + dz * anchor.uz()) / dist < COS35) continue;
                best = Math.max(best, win.top(anchor.x() + dx, anchor.z() + dz) - anchor.base());
            }
            return best;
        }
    }

    private static int cell(double v) {return (int) Math.floor(v + .5);}

    /** The anchor of a head: the channel head, or the wet start with the run that carries its water down to the river. */
    static Anchor anchor(ModelView v, RiverHeadDecoration.Site s) {
        double[] lx = s.lx(), lz = s.lz();
        int n = lx.length;
        if (n == 0) return new Anchor(cell(s.cx()), cell(s.cz()), 0, false, s.ux(), s.uz(), 0, 0, 0, List.of(), "no rill line");
        int idx = -1, lastX = Integer.MIN_VALUE, lastZ = Integer.MIN_VALUE;
        Col found = null;
        for (int i = n - 1; i >= 0; i--) {
            int x = cell(lx[i]), z = cell(lz[i]);
            if (x == lastX && z == lastZ) continue;
            lastX = x; lastZ = z;
            var c = v.column(x, z);
            if (c.river()) {idx = i; found = c; break;}
        }
        boolean channelHead = idx >= 0;
        if (!channelHead) idx = Math.clamp(s.wet(), 0, n - 1);
        double ux = s.ux(), uz = s.uz();
        if (n >= 2) {
            int a = idx < n - 1 ? idx : idx - 1, b = a + 1;
            double dx = lx[b] - lx[a], dz = lz[b] - lz[a], len = Math.hypot(dx, dz);
            if (len > 1e-9) {ux = dx / len; uz = dz / len;}
        }
        int ax = cell(lx[idx]), az = cell(lz[idx]);
        var ac = found != null ? found : v.column(ax, az);
        if (channelHead) return new Anchor(ax, az, idx, true, ux, uz, ac.top(), ac.waterTop(), ac.waterTop(), List.of(), null);
        // A dry line: walk down it to the first river water; its surface is the surface of the whole run (the water law has no step).
        var cells = new ArrayList<int[]>();
        int px = ax, pz = az;
        for (int i = idx - 1; i >= 0 && cells.size() <= RUN_MAX + 1; i--) {
            double x0 = lx[i + 1], z0 = lz[i + 1], dx = lx[i] - x0, dz = lz[i] - z0;
            int steps = Math.max(1, (int) Math.ceil(Math.hypot(dx, dz) * 2));
            for (int k = 1; k <= steps; k++) {
                int x = cell(x0 + dx * k / steps), z = cell(z0 + dz * k / steps);
                if (x == px && z == pz) continue;
                if (x != px && z != pz) cells.add(new int[]{x, pz});          // 4-connected path: step in x first
                cells.add(new int[]{x, z});
                px = x; pz = z;
            }
        }
        // the line ends before it meets river water: carry on along its last heading (the sampler's network is where it is going)
        if (n >= 2 && cells.size() <= RUN_MAX) {
            double dx = lx[0] - lx[1], dz = lz[0] - lz[1], len = Math.hypot(dx, dz);
            if (len > 1e-9) {
                double x = lx[0], z = lz[0];
                for (int k = 1; k <= RUN_MAX + 1; k++) {
                    x += dx / len; z += dz / len;
                    int cx = cell(x), cz = cell(z);
                    if (cx == px && cz == pz) continue;
                    if (cx != px && cz != pz) cells.add(new int[]{cx, pz});
                    cells.add(new int[]{cx, cz});
                    px = cx; pz = cz;
                }
            }
        }
        int join = -1;
        for (int i = 0; i < cells.size(); i++) {
            var c = v.column(cells.get(i)[0], cells.get(i)[1]);
            if (c.river()) {join = i; found = c; break;}
        }
        if (join < 0 || join > RUN_MAX) return new Anchor(ax, az, idx, false, ux, uz, ac.top(), ac.top(), ac.top(), List.of(), "no river water within " + RUN_MAX + " blocks");
        int w = found.waterTop();
        var run = new ArrayList<RunCell>();
        for (int i = 0; i < join; i++) {
            int x = cells.get(i)[0], z = cells.get(i)[1], t = v.column(x, z).top();
            if (t < w || t > w + 1) return new Anchor(ax, az, idx, false, ux, uz, ac.top(), w, ac.top(), List.of(), "ground " + t + " at run block " + i + " is not within [" + w + ", " + (w + 1) + "]");
            run.add(new RunCell(x, z, w, t));
        }
        if (ac.top() < w || ac.top() > w + 2) return new Anchor(ax, az, idx, false, ux, uz, ac.top(), w, ac.top(), List.of(), "anchor ground " + ac.top() + " is not within [" + w + ", " + (w + 2) + "]");
        return new Anchor(ax, az, idx, false, ux, uz, ac.top(), w, ac.top(), run, null);
    }

    // ---------------------------------------------------------------------------------------------------------------------
    // Eligible looks, scores, pick (pure of the ground)
    // ---------------------------------------------------------------------------------------------------------------------
    /** The looks the ground can make at full size, by id. */
    public static List<String> eligible(Ground g) {
        var out = new ArrayList<String>();
        if (g.face() >= 0 ? g.face() >= FACE_MIN && (g.soil() <= C_SOIL_MAX || g.rock() >= .12)
                : (g.soil() <= 2 || g.rock() >= .12) && g.h6() >= 3 && g.slope() >= .25) out.add("C");
        if (g.h6() >= 2 && g.slope() >= .15 && g.moisture() >= .40) out.add("A");
        if (g.slope() <= .35 && g.bCells() >= 10) out.add("B");
        return out;
    }

    private static double sm(double t) {return RiverMath.smooth(t);}

    public static double score(String look, Ground g) {
        return switch (look) {
            case "C" -> g.face() >= 0 ? sm((C_SOIL_MAX - g.soil()) / 1.5) + sm((g.rock() - .06) / .15) + sm((g.slope() - .2) / .3) + C_FACE_W * sm((g.face() - 3) / 4.0)
                    : sm((2.5 - g.soil()) / 2) + sm((g.rock() - .08) / .15) + sm((g.slope() - .35) / .30);
            case "A" -> sm((g.moisture() - .45) / .25) + sm((g.slope() - .15) / .25) * sm((.80 - g.slope()) / .25) + .5 * sm((g.h6() - 2) / 2);
            case "B" -> sm((.35 - g.slope()) / .25) + sm((g.moisture() - .40) / .30) + sm((g.wetland() - .20) / .40);
            default -> throw new IllegalArgumentException(look);
        } - (look.equals("B") ? bYield(g) : 0);
    }

    /** B is the look of the flat wet ground: where the measured ground also offers a rock face or a wall, B yields (SV-8f), so a pool is not built
     *  on a slope that could show a face or a hollow. Not applied to a ground whose face is not measured. */
    private static double bYield(Ground g) {
        if (g.face() < 0) return 0;
        var el = eligible(g);
        return el.contains("A") || el.contains("C") ? B_YIELD : 0;
    }

    /** {@code order}: the picked look first, then the other eligible looks by score; {@code plain} is the argmax without the jitter. */
    public record Pick(List<String> order, String picked, String plain) {}

    public static Pick pick(long seed, int head, Ground g) {
        var el = eligible(g);
        if (el.isEmpty()) return new Pick(List.of(), null, null);
        String best = null, plain = null;
        double bs = -1e9, ps = -1e9;
        for (var id : el) {
            double s = score(id, g);
            if (s > ps) {ps = s; plain = id;}
            double j = s + JITTER * (RiverMath.unit(seed, head, 9 + id.charAt(0), 0x5EE8) - .5);   // each look draws its own jitter
            if (j > bs) {bs = j; best = id;}
        }
        var order = new ArrayList<String>();
        order.add(best);
        final String pickedId = best;
        el.stream().filter(id -> !id.equals(pickedId)).sorted(Comparator.comparingDouble((String id) -> -score(id, g))).forEach(order::add);
        return new Pick(order, best, plain);
    }
    /** The jitter span on a look's score: plus or minus .45 (SV-8.2). Tests lower it to prove the variety needs it. */
    static double JITTER = .9;
    /** Look C's fit, measured on the ground (SV-8f): the widest face the three axes round the heading offer must be at least {@code FACE_MIN} wide
     *  (the card's width floor), on soil no deeper than {@code C_SOIL_MAX} unless the rock is near the surface; it scores {@code C_FACE_W} on top. */
    static final int FACE_MIN = 4;
    static final double C_SOIL_MAX = 3.0, C_FACE_W = .4, B_YIELD = 2.0;

    // ---------------------------------------------------------------------------------------------------------------------
    // Looks, plans
    // ---------------------------------------------------------------------------------------------------------------------
    public interface Look {
        String id();
        /** The plan of this look at the anchor, or a refusal. Pure of the model view; never reads a canvas. */
        Outcome build(ModelView view, Anchor anchor, Measures m);
    }

    public record Outcome(Plan plan, String refusal) {
        public static Outcome ok(Plan p) {return new Outcome(p, null);}
        public static Outcome refuse(String why) {return new Outcome(null, why);}
    }

    /** One block of a plan. {@code cut} marks an air placement that clears a column's ground (skipped, with its whole column, where a log stands in it). */
    public record Put(int x, int y, int z, BlockState state, boolean cut) {}

    static long key(int x, int z) {return ((long) x << 32) ^ (z & 0xFFFFFFFFL);}
    static boolean isWater(BlockState s) {return !s.getFluidState().isEmpty() && s.getFluidState().is(Fluids.WATER);}
    /** Falling water as a fall column holds it: the state vanilla gives a source's water over a drop. */
    public static BlockState falling() {return Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 8);}

    /** Everything one head will ever write, in the head's own frame (the frame of its site). */
    public static final class Plan {
        public final int head, anchorX, anchorZ, wrapSide;
        public final String look;
        public final List<Put> puts;
        public final Map<Long, Integer> rims;           // column -> solid at least up to this y
        /** Cells the plan clears (a cut) and then plants in: the plant stands where the ground was cleared, so it replaces no solid block. */
        public final Set<Long> cleared;
        public final List<RunCell> run;
        public final int minX, minZ, maxX, maxZ;
        private final Map<Long, List<Put>> byColumn = new HashMap<>();

        Plan(int head, String look, int ax, int az, int wrapSide, List<Put> puts, Map<Long, Integer> rims, List<RunCell> run) {
            this(head, look, ax, az, wrapSide, puts, rims, run, Set.of());
        }
        Plan(int head, String look, int ax, int az, int wrapSide, List<Put> puts, Map<Long, Integer> rims, List<RunCell> run, Set<Long> cleared) {
            this.cleared = Set.copyOf(cleared);
            this.head = head; this.look = look; this.anchorX = ax; this.anchorZ = az; this.wrapSide = wrapSide;
            this.puts = List.copyOf(puts); this.rims = Map.copyOf(rims); this.run = List.copyOf(run);
            int x0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
            for (var p : puts) {
                x0 = Math.min(x0, p.x()); x1 = Math.max(x1, p.x()); z0 = Math.min(z0, p.z()); z1 = Math.max(z1, p.z());
                byColumn.computeIfAbsent(key(p.x(), p.z()), k -> new ArrayList<>()).add(p);
            }
            for (var k : rims.keySet()) {
                int x = (int) (k >> 32), z = (int) (long) k;
                x0 = Math.min(x0, x); x1 = Math.max(x1, x); z0 = Math.min(z0, z); z1 = Math.max(z1, z);
            }
            for (var l : byColumn.values()) l.sort(Comparator.comparingInt(Put::y));
            minX = x0; minZ = z0; maxX = x1; maxZ = z1;
        }
        public boolean touches(int cMinX, int cMinZ, int ox, int oz) {
            return !puts.isEmpty() && maxX + ox >= cMinX && minX + ox <= cMinX + 15 && maxZ + oz >= cMinZ && minZ + oz <= cMinZ + 15;
        }
        public List<Put> column(int x, int z) {return byColumn.getOrDefault(key(x, z), List.of());}
        public Set<Long> waterCells3() {
            var out = new HashSet<Long>();
            for (var p : puts) if (isWater(p.state())) out.add(key3(p.x(), p.y(), p.z()));
            return out;
        }
        public int waterCount() {int n = 0; for (var p : puts) if (isWater(p.state())) n++; return n;}
    }

    static long key3(int x, int y, int z) {return ((long) (x & 0xFFFFF) << 40) | ((long) (y & 0xFFFFF) << 20) | (z & 0xFFFFF);}

    /** Collects a look's placements, last write per cell wins, and closes the plan: the 4-ring round every water cell becomes rim columns. */
    public static final class Builder {
        private final int head, ax, az, wrapSide;
        private final String look;
        private final Map<Long, Put> map = new LinkedHashMap<>();
        private final Map<Long, Integer> rims = new HashMap<>();
        private final List<RunCell> run = new ArrayList<>();
        public Builder(Anchor a, Measures m, String look, int wrapSide) {this(m.head, look, a.x(), a.z(), wrapSide);}
        public Builder(int head, String look, int ax, int az, int wrapSide) {this.head = head; this.look = look; this.ax = ax; this.az = az; this.wrapSide = wrapSide;}
        private final Set<Long> cleared = new HashSet<>();
        public Builder put(int x, int y, int z, BlockState s) {
            long k = key3(x, y, z);
            var old = map.get(k);
            if (old != null && old.cut() && !s.isAir() && !isWater(s) && !RiverHeadDecoration.solid(s)) cleared.add(k);   // a plant over a cleared cell
            map.put(k, new Put(x, y, z, s, false));
            return this;
        }
        /** Air that clears ground (a bench, a groove's lid). */
        public Builder cut(int x, int y, int z) {map.put(key3(x, y, z), new Put(x, y, z, Blocks.AIR.defaultBlockState(), true)); return this;}
        public Builder water(int x, int y, int z) {return put(x, y, z, Blocks.WATER.defaultBlockState());}
        public Builder fall(int x, int y, int z) {return put(x, y, z, falling());}
        public Builder rim(int x, int z, int top) {rims.merge(key(x, z), top, Math::max); return this;}
        public int size() {return map.size();}
        /** Writes the anchor's run: water along it, its lid cut where the ground stands one above the surface. */
        public Builder run(Anchor a) {
            for (var c : a.run()) {
                water(c.x(), c.y(), c.z());
                for (int y = c.y() + 1; y <= c.top() + 1; y++) cut(c.x(), y, c.z());
                run.add(c);
            }
            return this;
        }
        /** Closes the plan, or refuses it: too many placements, a footprint outside the anchor's box, a rim that would need a high dam. */
        public Outcome build(ModelView view) {
            // the rim: every 4-neighbour column of every water cell, solid up to the cell's y unless the plan itself puts a solid there
            for (var p : new ArrayList<>(map.values())) {
                if (!isWater(p.state())) continue;
                for (int[] d : SIDES) {
                    int x = p.x() + d[0], z = p.z() + d[1];
                    var q = map.get(key3(x, p.y(), z));
                    if (q != null && (isWater(q.state()) || (!q.cut() && !q.state().isAir()))) continue;
                    if (q == null) {                                     // model water standing there joins this water: it is not a wall
                        var mc = view.column(x, z);
                        if (mc.wet() && mc.waterTop() >= p.y() && mc.top() < p.y()) continue;
                    }
                    if (q != null && q.cut()) {map.remove(key3(x, p.y(), z));}
                    rims.merge(key(x, z), p.y(), Math::max);
                }
            }
            if (map.size() > MAX_PLACEMENTS) return Outcome.refuse("BOUNDS: " + map.size() + " placements");
            for (var p : map.values()) if (Math.abs(p.x() - ax) > HALF || Math.abs(p.z() - az) > HALF) return Outcome.refuse("BOUNDS: footprint leaves the anchor box");
            for (var e : rims.entrySet()) {
                int x = (int) (e.getKey() >> 32), z = (int) (long) e.getKey();
                if (Math.abs(x - ax) > HALF || Math.abs(z - az) > HALF) return Outcome.refuse("BOUNDS: rim leaves the anchor box");
                int top = view.column(x, z).top();
                // No dam above the model surface. A structure may still cut the bank later, checked at apply time.
                if (e.getValue() > top) return Outcome.refuse("RIM: water at " + e.getValue() + " over a rim column whose ground is " + top);
            }
            return Outcome.ok(new Plan(head, look, ax, az, wrapSide, new ArrayList<>(map.values()), rims, run, cleared));
        }
    }

    // ---------------------------------------------------------------------------------------------------------------------
    // Evaluation of one head
    // ---------------------------------------------------------------------------------------------------------------------
    public record Evaluation(Reason reason, String detail, String picked, String plain, String built, Plan plan, Ground ground, int anchorX, int anchorZ,
                             long nanos, int reads) {
        public boolean start() {return plan != null;}
    }

    /** The looks the generator uses: the three stubs of SV-8a (SV-8b, 8c, 8d replace the stubs' bodies). */
    public static List<Look> looks() {return List.of(new SeepFace(), new SeepBasin(), new SeepHollow());}

    public static Evaluation evaluate(ModelView v, RiverHeadDecoration.Site s) {return evaluate(v, s, looks());}

    public static Evaluation evaluate(ModelView model, RiverHeadDecoration.Site s, List<Look> looks) {
        long t0 = System.nanoTime();
        final Counted v = counting(model);
        if (s.source() != RiverNetwork.Source.RUNOFF_UPLAND) return no(Reason.CLASS, s.source().toString(), t0);
        if (s.look() != null) return no(Reason.LOOK, s.look().toString(), t0);
        if (!(s.arid() < .3)) return no(Reason.ARID, "arid " + s.arid(), t0);
        if (s.cold() && !SeepCandidate.allowCold) return no(Reason.COLD, "temperature " + s.temperature(), t0);
        var a = anchor(v, s);
        var win = new Window(v, a.x(), a.z());
        var ac = win.col(a.x(), a.z());
        if (a.g0() < v.sea() + 3) return no(Reason.LOW, "ground " + a.g0(), t0);
        if (ac.wet() && !ac.river()) return no(Reason.LAKE, "lake or sea water at the anchor", t0);
        int half = v.boundedHalf();
        if (half > 0 && (Math.abs(a.x()) > half - 48 || Math.abs(a.z()) > half - 48)) return no(Reason.EDGE, "anchor " + a.x() + "," + a.z(), t0);
        var g = ground(v, win, a, s);
        var pick = pick(s.seed(), s.head(), g);
        var m = new Measures(win, a, g, s.temperature(), s.seed(), s.head());
        if (pick.order().isEmpty()) return new Evaluation(Reason.GROUND, "no look fits the ground", null, null, null, null, g, a.x(), a.z(), System.nanoTime() - t0, v.reads());
        if (a.runFail() != null) return new Evaluation(Reason.RUN, a.runFail(), pick.picked(), pick.plain(), null, null, g, a.x(), a.z(), System.nanoTime() - t0, v.reads());
        var why = new StringBuilder();
        for (var id : pick.order()) {
            Look look = null;
            for (var l : looks) if (l.id().equals(id)) look = l;
            if (look == null) continue;
            var out = look.build(v, a, m);
            if (out.plan() != null) return new Evaluation(Reason.NONE, "", pick.picked(), pick.plain(), id, out.plan(), g, a.x(), a.z(), System.nanoTime() - t0, v.reads());
            why.append(id).append(": ").append(out.refusal()).append("; ");
        }
        return new Evaluation(Reason.FIT, why.toString().trim(), pick.picked(), pick.plain(), null, null, g, a.x(), a.z(), System.nanoTime() - t0, v.reads());
    }

    private static Evaluation no(Reason r, String detail, long t0) {return new Evaluation(r, detail, null, null, null, null, null, 0, 0, System.nanoTime() - t0, 0);}

    static Ground ground(ModelView v, Window win, Anchor a, RiverHeadDecoration.Site s) {
        double slope = v.surfaceSlope(a.x(), a.z()), soil = v.soilDepth(a.x(), a.z());
        int pairs = 0, steps = 0;
        for (int z = -6; z <= 6; z++) for (int x = -6; x <= 6; x++) {
            int t = win.top(a.x() + x, a.z() + z);
            if (x < 6) {pairs++; if (Math.abs(t - win.top(a.x() + x + 1, a.z() + z)) >= 2) steps++;}
            if (z < 6) {pairs++; if (Math.abs(t - win.top(a.x() + x, a.z() + z + 1)) >= 2) steps++;}
        }
        double rock = (double) steps / pairs;
        var m0 = new Measures(win, a, null, s.temperature(), s.seed(), s.head());
        double h6 = m0.rise(6);
        // connected cells within 5 blocks of the anchor, headward half-plane plus sides, whose top is in [base, base + 2]
        var seen = new HashSet<Long>();
        var queue = new ArrayList<int[]>();
        queue.add(new int[]{a.x(), a.z()});
        seen.add(key(a.x(), a.z()));
        int count = 0;
        for (int qi = 0; qi < queue.size(); qi++) {
            var c = queue.get(qi);
            int t = win.top(c[0], c[1]);
            if (t >= a.base() && t <= a.base() + 2) count++;
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int x = c[0] + d[0], z = c[1] + d[1], dx = x - a.x(), dz = z - a.z();
                if (Math.hypot(dx, dz) > 5 || dx * a.ux() + dz * a.uz() < -1.5 || !seen.add(key(x, z))) continue;
                int t2 = win.top(x, z);
                if (t2 >= a.base() && t2 <= a.base() + 2) queue.add(new int[]{x, z});
            }
        }
        var ac = win.col(a.x(), a.z());
        return new Ground(soil, rock, slope, h6, s.moisture(), ac.wetland(), count, SeepFace.affordance(win, a));
    }

    // ---------------------------------------------------------------------------------------------------------------------
    // Apply: the seam law
    // ---------------------------------------------------------------------------------------------------------------------
    /** Applies the part of {@code plan} that lies in the chunk whose minimum corner is (minX, minZ), at every wrap offset that reaches it. */
    public static void apply(RiverHeadDecoration.Canvas canvas, Plan plan, int minX, int minZ, List<BoundingBox> boxes) {
        int side = plan.wrapSide;
        if (side <= 0) {applyAt(canvas, plan, minX, minZ, 0, 0, boxes); return;}
        for (int oz = -side; oz <= side; oz += side) for (int ox = -side; ox <= side; ox += side)
            if (plan.touches(minX, minZ, ox, oz)) applyAt(canvas, plan, minX, minZ, ox, oz, boxes);
    }

    /** One copy of the plan, shifted by (ox, oz): the chunk's own columns only. */
    static void applyAt(RiverHeadDecoration.Canvas c, Plan plan, int minX, int minZ, int ox, int oz, List<BoundingBox> boxes) {
        if (!plan.touches(minX, minZ, ox, oz)) return;
        for (int z = minZ; z <= minZ + 15; z++) for (int x = minX; x <= minX + 15; x++) {
            int px = x - ox, pz = z - oz;
            var puts = plan.column(px, pz);
            Integer rim = plan.rims.get(key(px, pz));
            if (puts.isEmpty() && rim == null) continue;
            if (RiverHeadDecoration.boxed(boxes, x, z, Integer.MIN_VALUE, Integer.MAX_VALUE) || blocked(c, x, z, puts, rim)) continue;
            // A structure can leave its bank open. Keep the facing column intact instead of carving
            // a pool or vent into it. It becomes the rim, even below a previously planned shallow bed.
            boolean setback = !boxes.isEmpty() && facesStructure(boxes, x, z, puts);
            if (rim != null || setback) {
                if (!setback) fill(c, x, z, rim, rim - 8, null, true);
                // The rim stores only its highest level. A solid cap can hide cave air beside a deeper vent.
                // Consult adjacent plan cells only. Never read another terrain column or fill beneath the water.
                for (var side : SIDES) {
                    for (var neighbour : plan.column(px + side[0], pz + side[1])) {
                        int y = neighbour.y();
                        if (!setback && (y >= rim || hasPut(puts, y))) continue;
                        if (isWater(neighbour.state()) && c.get(x, y, z).isAir())
                            c.set(x, y, z, stoneOf(c, x, y - 1, z));
                    }
                }
            }
            if (setback) continue;
            boolean dryFall = !boxes.isEmpty() && "C".equals(plan.look) && notchExcluded(plan, puts, boxes, ox, oz);
            boolean plantsOk = plantsFit(c, plan, x, z, px, pz, puts, boxes);
            for (var p : puts) {
                if (!plantsOk && isPlant(p)) continue;
                // A face cuts the landing clear before adding the flow. Keep the cut and the pool.
                boolean omit = dryFall && p.state().is(Blocks.WATER) && p.state().getValue(LiquidBlock.LEVEL) != 0;
                c.set(x, p.y(), z, omit ? Blocks.AIR.defaultBlockState() : p.state());
            }
            for (var p : puts) {
                if (isWater(p.state())) fill(c, x, z, p.y() - 1, p.y() - 8, puts, true);
            }
        }
    }

    /** SeepFace's level-1 lip needs its adjacent source. Mirror the notch column's two structure
     *  exclusions from the plan and world-space boxes, even when the notch is in another chunk. */
    private static boolean notchExcluded(Plan plan, List<Put> puts, List<BoundingBox> boxes, int ox, int oz) {
        for (var lip : puts) {
            if (!lip.state().is(Blocks.WATER) || lip.state().getValue(LiquidBlock.LEVEL) != 1) continue;
            for (var side : SIDES) {
                var column = plan.column(lip.x() + side[0], lip.z() + side[1]);
                for (var p : column) {
                    if (p.y() != lip.y() || !p.state().is(Blocks.WATER) || p.state().getValue(LiquidBlock.LEVEL) != 0) continue;
                    int x = p.x() + ox, z = p.z() + oz;
                    return RiverHeadDecoration.boxed(boxes, x, z, Integer.MIN_VALUE, Integer.MAX_VALUE)
                            || facesStructure(boxes, x, z, column);
                }
            }
        }
        return false;
    }

    /** Use the gathered boxes in world coordinates. Never inspect the neighbouring chunk's terrain. */
    private static boolean facesStructure(List<BoundingBox> boxes, int x, int z, List<Put> puts) {
        for (var p : puts) {
            if (!isWater(p.state()) && !p.state().is(Blocks.WATER)) continue;
            for (var side : SIDES)
                if (RiverHeadDecoration.boxed(boxes, x + side[0], z + side[1], p.y(), p.y())) return true;
        }
        return false;
    }

    /** Check and place through the same bounded walk. Rims fill water, supports stop at water or a planned cell. */
    private static boolean fill(RiverHeadDecoration.Canvas c, int x, int z, int top, int limit, List<Put> supports, boolean write) {
        for (int y = top; y > limit; y--) {
            var b = c.get(x, y, z);
            if (RiverHeadDecoration.solid(b) || (supports != null && (isWater(b) || hasPut(supports, y)))) break;
            if (RiverHeadDecoration.protectedBlock(b)) return false;
            if (write) c.set(x, y, z, stoneOf(c, x, y - 1, z));
        }
        return true;
    }

    private static boolean hasPut(List<Put> puts, int y) {for (var p : puts) if (p.y() == y) return true; return false;}

    /** A put that is a plant (or other non-solid, non-water, non-air cover): it must never replace a tree or any solid block. */
    private static boolean isPlant(Put p) {
        var s = p.state();
        return !p.cut() && !s.isAir() && !isWater(s) && !RiverHeadDecoration.solid(s) && !s.is(RiverHeadDecoration.vent());
    }

    /** Basin cane is planned one step from pool water. A protected column or its setback can remove
     *  that water. Check the plan in its own frame and the boxes in world space, never a neighbour chunk. */
    static boolean byPoolWater(Plan plan, Put root, int x, int z, List<BoundingBox> boxes) {
        for (var side : SIDES) {
            var adjacent = plan.column(root.x() + side[0], root.z() + side[1]);
            for (var q : adjacent) {
                if (q.y() != root.y() - 1 || !isWater(q.state())) continue;
                int nx = x + side[0], nz = z + side[1];
                if (boxes.isEmpty()) return true;
                if (RiverHeadDecoration.boxed(boxes, nx, nz, Integer.MIN_VALUE, Integer.MAX_VALUE)
                        || facesStructure(boxes, nx, nz, adjacent)) continue;
                // Across a seam the other decorator can see our chunk as blind (StructureReach).
                // In that case it will set the pool back even if our own box list is more precise.
                if ((nx >> 4 != x >> 4 || nz >> 4 != z >> 4)
                        && boxes.stream().anyMatch(b -> b.intersects(x & ~15, z & ~15, x | 15, z | 15))) continue;
                return true;
            }
        }
        return false;
    }

    /** Reject the whole plant column on an obstruction or an unsupported cane root. */
    private static boolean plantsFit(RiverHeadDecoration.Canvas c, Plan plan, int x, int z, int px, int pz,
                                     List<Put> puts, List<BoundingBox> boxes) {
        boolean checkedCane = false;
        for (var p : puts) {
            if (!isPlant(p) || hasCut(puts, p.y())) continue;
            if (!checkedCane && p.state().is(Blocks.SUGAR_CANE)) {
                // Puts run bottom up. The margin filter may have dropped the intended mud.
                int y = p.y() - 1;
                var base = c.get(x, y, z);
                for (var q : puts) if (q.y() == y) base = q.state();
                if (!base.is(BlockTags.SUPPORTS_SUGAR_CANE) || !byPoolWater(plan, p, x, z, boxes)) return false;
                checkedCane = true;
            }
            var cur = c.get(x, p.y(), z);
            if (isTree(cur)) return false;                                    // a plant never replaces a tree,
            if (RiverHeadDecoration.solid(cur) && !plan.cleared.contains(key3(px, p.y(), pz))) return false;   // nor a solid block the plan has not cleared
        }
        return true;
    }

    /** A log, wood or leaves: by tag, and by block name so a canvas without loaded tags reads the same. */
    static boolean isTree(BlockState s) {
        if (s.is(BlockTags.LOGS) || s.is(BlockTags.LEAVES)) return true;
        var path = BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
        return path.endsWith("_log") || path.endsWith("_wood") || path.endsWith("_leaves");
    }

    private static boolean hasCut(List<Put> puts, int y) {for (var p : puts) if (p.cut() && p.y() == y) return true; return false;}

    /** Refuse the column before any rim, cut or water is placed, including implicit fills below the plan. */
    private static boolean blocked(RiverHeadDecoration.Canvas c, int x, int z, List<Put> puts, Integer rim) {
        if (rim != null && !fill(c, x, z, rim, rim - 8, null, false)) return true;
        for (var p : puts) {
            if (RiverHeadDecoration.protectedBlock(c.get(x, p.y(), z))) return true;
            if (isWater(p.state()) && !fill(c, x, z, p.y() - 1, p.y() - 8, puts, false)) return true;
        }
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (var p : puts) if (p.cut()) {lo = Math.min(lo, p.y()); hi = Math.max(hi, p.y());}
        for (int y = lo; y <= hi; y++) if (c.get(x, y, z).is(BlockTags.LOGS)) return true;
        return false;
    }

    /** The column's own stone: the first block at or under {@code y} that is solid and not soil, within 12 blocks. */
    static BlockState stoneOf(RiverHeadDecoration.Canvas c, int x, int y, int z) {
        for (int yy = y; yy > y - 12; yy--) {
            var b = c.get(x, yy, z);
            if (RiverHeadDecoration.solid(b) && !RiverHeadDecoration.protectedBlock(b) && !RiverHeadDecoration.soil(b) && !b.is(Blocks.MUD) && !b.is(Blocks.ROOTED_DIRT) && !b.is(Blocks.GRAVEL)
                    && !b.is(Blocks.SAND) && !b.is(Blocks.RED_SAND) && !b.is(Blocks.CLAY) && !b.is(Blocks.MOSS_BLOCK)) return b;
        }
        return Blocks.STONE.defaultBlockState();
    }

    // ---------------------------------------------------------------------------------------------------------------------
    // The water law checker, the run law, visibility, shape
    // ---------------------------------------------------------------------------------------------------------------------
    /** Violations of the water law on a canvas the plan has been applied to (empty = holds). Reads only the plan's water cells and what stands round them. */
    public static List<String> violations(RiverHeadDecoration.Canvas c, Plan plan) {
        var out = new ArrayList<String>();
        for (var p : plan.puts) {
            if (!isWater(p.state())) continue;
            int x = p.x(), y = p.y(), z = p.z();
            if (!isWater(c.get(x, y, z))) continue;                              // a column left untouched (structure box, log) placed no water
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                var b = c.get(x + d[0], y, z + d[1]);
                if (!isWater(b) && !RiverHeadDecoration.solid(b)) out.add("side " + (x + d[0]) + "," + y + "," + (z + d[1]) + " of water " + x + "," + y + "," + z + " is " + b);
            }
            var below = c.get(x, y - 1, z);
            if (!isWater(below) && !RiverHeadDecoration.solid(below)) out.add("below water " + x + "," + y + "," + z + " is " + below);
        }
        out.addAll(runViolations(plan));
        return out;
    }

    /** The run's own law: its surface never rises along it, and every column's groove is 1 or 2 deep. */
    public static List<String> runViolations(Plan plan) {
        var out = new ArrayList<String>();
        int prev = Integer.MAX_VALUE;
        for (var r : plan.run) {
            if (r.y() > prev) out.add("run surface rises to " + r.y() + " at " + r.x() + "," + r.z());
            prev = r.y();
            int groove = r.top() - r.y() + 1;
            if (groove < 1 || groove > 2) out.add("run groove " + groove + " deep at " + r.x() + "," + r.z());
        }
        return out;
    }

    /** SV-8.4: the longest horizontal extent of the footprint's biggest 8-connected set of changed columns, the vertical relief, the water cells. */
    public record Visibility(int extent, int relief, int water) {}

    public static Visibility visibility(Plan plan) {
        var cols = new HashSet<Long>();
        int water = 0, hi = Integer.MIN_VALUE, waterLo = Integer.MAX_VALUE, lo = Integer.MAX_VALUE;
        for (var p : plan.puts) {
            if (p.cut()) continue;
            cols.add(key(p.x(), p.z()));
            hi = Math.max(hi, p.y()); lo = Math.min(lo, p.y());
            if (isWater(p.state())) {water++; waterLo = Math.min(waterLo, p.y());}
        }
        int extent = 0;
        var left = new HashSet<>(cols);
        while (!left.isEmpty()) {
            long start = left.iterator().next();
            var stack = new ArrayList<Long>();
            stack.add(start); left.remove(start);
            int x0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z0 = Integer.MAX_VALUE, z1 = Integer.MIN_VALUE;
            while (!stack.isEmpty()) {
                long k = stack.remove(stack.size() - 1);
                int x = (int) (k >> 32), z = (int) k;
                x0 = Math.min(x0, x); x1 = Math.max(x1, x); z0 = Math.min(z0, z); z1 = Math.max(z1, z);
                for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                    long nk = key(x + dx, z + dz);
                    if (left.remove(nk)) stack.add(nk);
                }
            }
            extent = Math.max(extent, Math.max(x1 - x0 + 1, z1 - z0 + 1));
        }
        int relief = hi == Integer.MIN_VALUE ? 0 : water > 0 ? hi - waterLo : hi - lo;
        return new Visibility(extent, relief, water);
    }

    /** 4 pi A / P^2 with P the number of cell edges on the boundary: a rasterised disc is about .6 to .7, a compact square .785, a lobed shape less. */
    public static double circularity(Set<Long> cells) {
        if (cells.isEmpty()) return 0;
        int edges = 0;
        for (long k : cells) {
            int x = (int) (k >> 32), z = (int) k;
            if (!cells.contains(key(x + 1, z))) edges++;
            if (!cells.contains(key(x - 1, z))) edges++;
            if (!cells.contains(key(x, z + 1))) edges++;
            if (!cells.contains(key(x, z - 1))) edges++;
        }
        return 4 * Math.PI * cells.size() / ((double) edges * edges);
    }

    /** Whether the cells fill their equal-area disc round the centroid to 85 % or more (a stamped round template does). */
    public static boolean isDisc(Set<Long> cells) {
        if (cells.size() < 4) return false;
        double cx = 0, cz = 0;
        for (long k : cells) {cx += (int) (k >> 32); cz += (int) k;}
        cx /= cells.size(); cz /= cells.size();
        double r = Math.sqrt(cells.size() / Math.PI);
        int inter = 0, disc = 0;
        for (int z = (int) Math.floor(cz - r - 2); z <= cz + r + 2; z++) for (int x = (int) Math.floor(cx - r - 2); x <= cx + r + 2; x++) {
            if (Math.hypot(x - cx, z - cz) > r) continue;
            disc++;
            if (cells.contains(key(x, z))) inter++;
        }
        return disc > 0 && (double) inter / (cells.size() + disc - inter) >= .85;
    }

    /** The water cells of a plan as a set of columns (for the shape tests). */
    public static Set<Long> waterColumns(Plan plan) {
        var out = new HashSet<Long>();
        for (var p : plan.puts) if (isWater(p.state())) out.add(key(p.x(), p.z()));
        return out;
    }
}
