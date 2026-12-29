package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Freezing;
import org.realisticworldgen.planet.KarstSurface;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverNetwork;
import org.realisticworldgen.planet.RiverTypes;
import org.realisticworldgen.planet.riverform.RiverDecorLaw;
import org.realisticworldgen.planet.riverform.RiverMath;
import org.realisticworldgen.planet.riverform.RiverType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * RIVER-TYPES-V2 RT-8: the painter family of the decor types, behind the dispatch of {@link RiverBedPainters}, and the column reading
 * the surface pass asks ({@link #read}) for the parts of them that are not a wet bed block.
 *
 * <ul>
 * <li><b>T6 sand-bed ripples.</b> Transverse rows of sand a block high in water 1.6 to 4 blocks deep, every 2 to 8 blocks
 *     ({@link RiverDecorLaw#ripples}): the trough columns between two crests are lowered one block. Lowering only.</li>
 * <li><b>T23 spring creek.</b> The spring-head pool ({@link RiverDecorLaw#springPool}): the real ground scoured by 2 to 5 vents and
 *     lowered into the head's ground (no rim is built), watered to the creek's first plane, a pale sand floor and a calcite mouth at each
 *     vent. The vent columns get bubbles from {@link RiverDecorEmitters}.</li>
 * <li><b>T16 geothermal.</b> White sinter (travertine, calcite, diorite) on the bed in patches and on the banks for 1 to 3 blocks; steam
 *     from {@link RiverDecorEmitters}; the reach is never frozen (the aufeis branch of {@link #read} asks {@link Freezing#freezesRiver} with the
 *     reach's own flag; the frozen river biome applies the same rule in {@code PlanetBiomeSource.riverFor}).</li>
 * <li><b>T17 aufeis.</b> On a FROZEN reach that carries the AUFEIS modifier, sheets of packed and blue ice 1 to 3 blocks thick on the
 *     floor beside the channel (low ground the channel's overflow reaches: within {@link #AUFEIS_OUT} blocks of the water edge), as a field
 *     long along the flow and broken across it.</li>
 * </ul>
 *
 * <p>Every answer is a pure function of (reach, arc position, lateral position, column), so two chunks agree on a border.
 * {@link #read} is cheap on a planet or a column that has none of these: one index lookup (built once per planet) and a distance test.
 */
final class RiverDecorPainters {
    private RiverDecorPainters() {}

    /** True: this family lays its own bed. */
    static final boolean INSTALLED = true;

    /** What the surface pass does with a column. */
    enum Kind {NONE, POOL, VENT, SINTER, AUFEIS, POND, SCAR, CUTBANK, POINTBAR, ISLAND, MIDBAR}

    /** The column as the surface pass must see it, and what to lay on it; {@code rebuild} asks the generator to rebuild the column to the
     *  sample's exact envelope (a pool outside the channel); {@code aux} is the aufeis strength. */
    record Reading(PlanetModel.Sample sample, Kind kind, int layers, double aux, boolean rebuild) {
        static Reading none(PlanetModel.Sample s) { return new Reading(s, Kind.NONE, 0, 0, false); }
    }

    /** Sinter reaches this many blocks from the water edge (1 to 3, from the column hash). */
    static final double SINTER_OUT = 3;
    /** Aufeis lies over the floor within this many blocks of the water edge (the sheets are the overflow of the channel, so they touch it), on
     *  ground at most {@code AUFEIS_RISE} blocks over the river's plane. */
    static final double AUFEIS_OUT = 3, AUFEIS_RISE = 2;
    private static final double SEARCH = 6.5;
    private static final long SALT_AUFEIS = 0xA0FE15L;
    private static final int SALT_BLOCK = 0x8A1, SALT_SIZE = 0x8A5;
    private static final double TILE_HALF = 32;

    // ------------------------------------------------------------------------------------------------ the dispatch

    private static final RiverBedPainters.Painter GEO_BED = RiverDecorPainters::paintGeothermalBed;

    /** The painter of a type of this family: the geothermal bed; the other types lay their bed as before (their features are lowered or laid
     *  by {@link #read}). */
    static RiverBedPainters.Painter of(RiverType type) {
        return type == RiverType.GEOTHERMAL ? GEO_BED : RiverBedPainters.LEGACY;
    }

    /** The wet bed of a geothermal reach: white sinter in patches over the river's own bed. */
    static BlockState paintGeothermalBed(RiverBedPainters.Column c) {
        if (c.depth < 2 && patch(c.model.seed, c.x, c.y, c.z) < .45) return sinter(c.model.seed, c.x, c.y, c.z);
        return RiverBedPainters.legacy(c);
    }

    private static double patch(long seed, int x, int y, int z) {
        return Noise.value(seed ^ 0x6E07L, x / 5.0, y / 3.0, z / 5.0) * .5 + .5;
    }

    /** One sinter block of a patch of the column: travertine, calcite and a little diorite. */
    static BlockState sinter(long seed, int x, int y, int z) {
        return switch (sinterPick(seed, x, y, z)) {
            case 0 -> WorldgenContent.TRAVERTINE.defaultBlockState();
            case 1 -> Blocks.CALCITE.defaultBlockState();
            default -> Blocks.DIORITE.defaultBlockState();
        };
    }

    /** Which sinter block (0 travertine, 1 calcite, 2 diorite), pure. */
    static int sinterPick(long seed, int x, int y, int z) {
        double p = patch(seed ^ 0x51L, x, y, z);
        return p < .55 ? 0 : p < .88 ? 1 : 2;
    }

    // ------------------------------------------------------------------------------------------------ the index

    /** A spring head: its reach and its block column. {@code karst} marks the resurgence of a sinking river (RT-11b): its pool is larger. */
    record Head(int cell, int x, int z, boolean karst) {
        Head(int cell, int x, int z) { this(cell, x, z, false); }
    }

    /** How many nodes down its reach a resurgence head may slide from node 8 to find a flat river plane for its pool (RT-11b). */
    static final int KARST_SLIDE = 6;

    /** What the planet holds of this family, built once from the finished planet. */
    static final class Index {
        boolean anySand, anyGeo, anyAufeis;
        final Map<Long, List<Head>> buckets = new HashMap<>();
        final List<Head> heads = new ArrayList<>();

        boolean any() { return anySand || anyGeo || anyAufeis || !heads.isEmpty(); }

        static long bucket(int x, int z) { return ((long) (x >> 6) << 32) ^ ((z >> 6) & 0xFFFFFFFFL); }

        static Index build(PlanetModel model) {
            Index ix = new Index();
            RiverTypes store = model.riverTypes();
            for (int slot = 0; slot < store.reachCount(); slot++) {
                int cell = store.cell(slot);
                boolean spring = false;
                for (int k = 0; k <= 16; k++) {
                    RiverType t = store.station(slot, k);
                    if (t == RiverType.SAND_BED) ix.anySand = true;
                    else if (t == RiverType.GEOTHERMAL) ix.anyGeo = true;
                    else if (t == RiverType.SPRING_CREEK && k <= 1) spring = true;
                    if ((store.modifiers(cell, k / 16.0) & RiverType.MOD_AUFEIS) != 0) ix.anyAufeis = true;
                }
                if (spring && model.rivers.source(cell) == RiverNetwork.Source.SPRING) {
                    double[] f = RiverTypes.frame(model, cell, 0);
                    Head h = new Head(cell, (int) Math.floor(f[0]), (int) Math.floor(f[1]));
                    ix.heads.add(h);
                    ix.buckets.computeIfAbsent(bucket(h.x, h.z), b -> new ArrayList<>()).add(h);
                }
            }
            // RT-11b: the resurgence of every committed karst swallet is a spring head at node 8 of its receiver's reach. Where the river
            // plane is not flat there (a step or a fall: the pool would stand over the lower channel), the head slides down the reach, node
            // by node, to the nearest station whose ground holds a full pool; only when none does the head stays at node 8 and holds no pool.
            for (var r : KarstSurface.of(model).resurgences()) {
                if (model.riverTypes().slotOf(r.cell()) < 0) continue;
                Head first = null, fullPool = null, chosen = null;
                for (int dk = 0; dk <= KARST_SLIDE && chosen == null; dk++) {
                    double[] f = RiverTypes.frame(model, r.cell(), (KarstSurface.HEAD_NODE + dk) / 16.0);
                    int hx = (int) Math.floor(f[0]), hz = (int) Math.floor(f[1]);
                    var at = model.column(hx, hz);
                    if (RiverTypes.standingWater(model, hx, hz, at)) continue; // a resurgence into a lake or the sea is no spring pool: the water body owns the column
                    Head h = new Head(r.cell(), hx, hz, true);
                    if (first == null) first = h;
                    var pool = buildPool(model, h);
                    if (pool.isEmpty()) continue;
                    if (fullPool == null) fullPool = h;
                    if (!ellipseLike(pool)) chosen = h;
                }
                Head h = chosen != null ? chosen : fullPool != null ? fullPool : first;
                if (h == null) continue;
                ix.heads.add(h);
                ix.buckets.computeIfAbsent(bucket(h.x, h.z), b -> new ArrayList<>()).add(h);
            }
            return ix;
        }
    }

    /** RG-11 (FIRM): the largest share of a pool's shoreline within a block of its equal-moment ellipse, for a body of {@link #RG11_MIN_AREA}+ columns. */
    static final double RG11_SHARE = .60;
    static final int RG11_MIN_AREA = 100;

    /** RTL-B2 siting: whether a pool is too like an ellipse to be a resurgence (RG-11; a smaller body is not judged). The head then slides on
     *  to the next station of its reach whose ground makes a pool of a natural outline, as it does where the plane is not flat. */
    static boolean ellipseLike(RiverDecorLaw.Pool pool) {
        if (pool.area() < RG11_MIN_AREA) return false;
        List<int[]> cells = pool.columns();
        int xmin = Integer.MAX_VALUE, xmax = Integer.MIN_VALUE, zmin = Integer.MAX_VALUE, zmax = Integer.MIN_VALUE;
        java.util.Set<Long> in = new java.util.HashSet<>();
        for (int[] c : cells) {
            xmin = Math.min(xmin, c[0]); xmax = Math.max(xmax, c[0]); zmin = Math.min(zmin, c[1]); zmax = Math.max(zmax, c[1]);
            in.add(((long) c[0] << 32) ^ (c[1] & 0xFFFFFFFFL));
        }
        final int x0 = xmin - 2, z0 = zmin - 2;
        var mask = org.realisticworldgen.planet.riverform.RiverShapeMetrics.Mask.of(xmax - xmin + 5, zmax - zmin + 5, (i, j) -> in.contains(((long) (x0 + i) << 32) ^ ((z0 + j) & 0xFFFFFFFFL)));
        return org.realisticworldgen.planet.riverform.RiverShapeMetrics.ellipseShare(mask) > RG11_SHARE;
    }

    static Index index(PlanetModel model) {
        return model.riverTypes().memo("decor.index", () -> Index.build(model));
    }

    /** The spring-head pool of a head: built on the first column that asks, from the real ground round the head. */
    static RiverDecorLaw.Pool pool(PlanetModel model, Head head) {
        return model.riverTypes().memo(Map.of("decor.pool", head.cell()), () -> buildPool(model, head));
    }

    static RiverDecorLaw.Pool buildPool(PlanetModel model, Head head) {
        int n = (int) (2 * TILE_HALF), x0 = head.x() - (int) TILE_HALF, z0 = head.z() - (int) TILE_HALF;
        // the creek's first water plane: the head-most channel column that carries water
        double level = Double.NaN;
        for (int i = 0; i <= 40 && Double.isNaN(level); i++) {
            double[] f = RiverTypes.frame(model, head.cell(), i * .004);
            var c = model.column((int) Math.floor(f[0]), (int) Math.floor(f[1]));
            // a resurgence (RT-11b) sits where the river may drop over a step, so it holds the river's own plane, not the stepped water over it
            if (c.channelDistance() < 1 && Double.isFinite(c.water())) level = Math.floor(head.karst() && Double.isFinite(c.riverWater()) ? c.riverWater() : c.water());
        }
        if (head.karst()) {
            // a resurgence head may sit anywhere down its reach (it slides to a flat stretch): its plane is the river's own plane at the head
            var hc = model.column(head.x(), head.z());
            level = hc.channelDistance() < 1 && Double.isFinite(hc.riverWater()) ? Math.floor(hc.riverWater()) : Double.NaN;
        }
        if (Double.isNaN(level)) return RiverDecorLaw.Pool.none(x0, z0, 0);
        if (head.karst()) {
            // a resurgence on a step of the river is a fall, not a pool: the river's own plane must be flat (within a riffle's riser) round the head,
            // or the pool's water would stand over the lower channel beside it
            double lowest = level;
            for (int dz = -9; dz <= 9; dz++) for (int dx = -9; dx <= 9; dx++) {
                var c = model.column(head.x() + dx, head.z() + dz);
                if (c.channelDistance() < 1 && Double.isFinite(c.riverWater())) {
                    if (Math.abs(c.riverWater() - level) > RiverTypes.RISER) return RiverDecorLaw.Pool.none(x0, z0, level);
                    lowest = Math.min(lowest, Math.floor(c.riverWater()));
                }
            }
            level = lowest; // never above a channel column beside it: the pool's water stands at the lowest block-plane of the flat stretch
        }
        double[] orig = new double[n * n];
        boolean[] wet = new boolean[n * n];
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) {
            var c = model.column(x0 + i, z0 + j);
            orig[j * n + i] = c.height();
            wet[j * n + i] = Double.isFinite(c.water());
        }
        // a creek's spring head is 5 to 9 blocks across; the resurgence of a whole river (RT-11b) is 8 to 14
        double size = head.karst() ? 8 + 6 * RiverMath.unit(model.seed, head.cell(), 0, SALT_SIZE) : 5 + 4 * RiverMath.unit(model.seed, head.cell(), 0, SALT_SIZE);
        return RiverDecorLaw.springPool(model.seed, head.cell(), orig, wet, n, n, x0, z0, head.x() + .5 - x0, head.z() + .5 - z0, size, level, head.karst());
    }

    /** The pool that owns the block column, or null. */
    private static RiverDecorLaw.Pool poolOf(PlanetModel model, Index ix, int x, int z, boolean wetNow) {
        for (int bz = -1; bz <= 1; bz++) for (int bx = -1; bx <= 1; bx++) {
            List<Head> hs = ix.buckets.get(Index.bucket(x + 64 * bx, z + 64 * bz));
            if (hs == null) continue;
            for (Head h : hs) {
                if (Math.abs(x - h.x()) > TILE_HALF || Math.abs(z - h.z()) > TILE_HALF) continue;
                // a resurgence pool hollows the river's own wet bed; the dry valley above it keeps its bar (the pool never reaches up the valley)
                if (h.karst() && !wetNow) continue;
                var p = pool(model, h);
                if (!p.isEmpty() && p.inPool(x, z)) return p;
            }
        }
        return null;
    }

    /** The vent columns within {@code radius} blocks of (x, z): {x, z, floorY} (for the bubble emitters). */
    static List<int[]> ventsNear(PlanetModel model, int x, int z, int radius) {
        Index ix = index(model);
        List<int[]> out = new ArrayList<>();
        for (Head h : ix.heads) {
            if (Math.abs(x - h.x()) > radius + TILE_HALF || Math.abs(z - h.z()) > radius + TILE_HALF) continue;
            var p = pool(model, h);
            if (p.isEmpty()) continue;
            for (int[] v : p.ventColumns()) {
                if (Math.abs(v[0] - x) <= radius && Math.abs(v[1] - z) <= radius) out.add(new int[] {v[0], v[1], (int) Math.floor(p.floor(v[0], v[1]))});
            }
        }
        return out;
    }

    /** Whether the block column is water of a GEOTHERMAL reach (for the steam emitter). */
    static boolean geothermalWater(PlanetModel model, int x, int z) {
        if (!index(model).anyGeo) return false;
        var s = model.column(x, z);
        if (!(s.channelDistance() < 1) || !Double.isFinite(s.water())) return false;
        var at = RiverTypes.where(model, x, z);
        return at != null && model.riverTypes().at(at.cell(), at.t()) == RiverType.GEOTHERMAL;
    }

    // ------------------------------------------------------------------------------------------------ the reading

    /** The reading of a sampler column ({@code s} may already be another family's reading). */
    static Reading read(PlanetModel model, PlanetModel.Sample s, int x, int z) {
        Reading multi = MultiThreadPainter.read(model, s, x, z); // RT-25b: islands and mid bars of the multi-thread rivers
        if (multi != null) return multi;
        Reading small = SmallMeanderBedPainter.read(model, s, x, z); // RT-25c: cut-off ponds and scars, cut banks, point bars
        if (small != null) return small;
        Index ix = index(model);
        if (!ix.any()) return Reading.none(s);
        if (!ix.heads.isEmpty()) {
            var pool = poolOf(model, ix, x, z, Double.isFinite(s.water()));
            if (pool != null) {
                double floor = Math.min(pool.floor(x, z), s.height());
                return new Reading(withHeightWater(s, floor, pool.level), pool.vent(x, z) ? Kind.VENT : Kind.POOL, 2, 0, true);
            }
        }
        double cd = s.channelDistance();
        if (ix.anySand && cd < 1 && Double.isFinite(s.water()) && Double.isFinite(s.riverWater())) {
            // A sand-bed reach can contain a rapid. Keep its rough bed intact between the boulders
            // (SMALL 847 at -3391, 1964). A falling face has its own water column and keeps its trough.
            if (s.rapid() > 0 && !Double.isFinite(s.fallingWater())) return Reading.none(s);
            double depth = s.water() - s.height();
            if (depth >= RiverDecorLaw.MIN_DEPTH && depth <= RiverDecorLaw.MAX_DEPTH) {
                var at = RiverTypes.where(model, x, z);
                if (at != null && model.riverTypes().at(at.cell(), at.t()) == RiverType.SAND_BED) {
                    double half = model.rivers.width(at.cell(), at.t(), 0);
                    double u = RiverTypes.lateral(model, at.cell(), at.t(), x, z);
                    if (Math.abs(u) <= half - RiverDecorLaw.EDGE_MARGIN && !RiverTypes.standingWater(model, x, z, s)) {
                        int low = ripples(model, at.cell()).lowering(at.t() * model.rivers.reachLength(at.cell()), u);
                        if (low > 0) return new Reading(withHeightWater(s, s.height() - low, s.water()), Kind.NONE, 0, 0, false);
                    }
                }
            }
        }
        boolean cold = ix.anyAufeis && Freezing.freezesMovingWater(s.temperature());
        if ((ix.anyGeo || cold) && cd >= 1 && cd < SEARCH && Double.isFinite(s.riverWater()) && s.height() <= s.riverWater() + 3) {
            var at = RiverTypes.whereWithin(model, x, z, SEARCH);
            if (at == null) return Reading.none(s);
            RiverTypes store = model.riverTypes();
            RiverType type = store.at(at.cell(), at.t());
            double half = model.rivers.width(at.cell(), at.t(), 0);
            double u = RiverTypes.lateral(model, at.cell(), at.t(), x, z);
            double out = Math.abs(u) - half;
            if (type == RiverType.GEOTHERMAL) {
                if (out < 0) return Reading.none(s);
                if (out <= 1 + (SINTER_OUT - 1) * RiverMath.unit(model.seed, x, z, SALT_BLOCK + 1)) return new Reading(s, Kind.SINTER, 1 + (RiverMath.unit(model.seed, x, z, SALT_BLOCK + 2) < .4 ? 1 : 0), 0, false);
                return Reading.none(s);
            }
            if (cold && type != null && (store.modifiers(at.cell(), at.t()) & RiverType.MOD_AUFEIS) != 0 && Freezing.freezesRiver(s.temperature(), type == RiverType.GEOTHERMAL)
                    && s.height() <= s.riverWater() + AUFEIS_RISE) {
                double extent = AUFEIS_OUT;
                // the distance to the wet edge is the SAMPLER's own (channel distance in half-widths, cd >= 1 is outside its channel): the reach
                // frame's lateral offset is off by a block or two at a bend, and the sheets must touch the water the sampler lays
                double edge = (cd - 1) * half;
                if (edge <= extent) {
                    double sArc = at.t() * model.rivers.reachLength(at.cell());
                    double f = Noise.value(model.seed ^ SALT_AUFEIS, sArc / 11.0, 0, u / 3.2) * .5 + .5;
                    if (f > .38 + .3 * out / extent) return new Reading(s, Kind.AUFEIS, f > .85 ? 3 : f > .7 ? 2 : 1, f, false);
                }
            }
        }
        return Reading.none(s);
    }

    /** The ripples of a reach, built on the first column that asks. */
    static RiverDecorLaw.Ripples ripples(PlanetModel model, int cell) {
        return model.riverTypes().memo(Map.of("decor.ripples", cell), () -> {
            double length = model.rivers.reachLength(cell);
            double full = 2 * model.rivers.width(cell, .5, 0);
            return RiverDecorLaw.ripples(model.seed, cell, length, full);
        });
    }

    // ------------------------------------------------------------------------------------------------ blocks

    /** How many blocks of the column's top the kind lays. */
    static int layers(Reading r) { return r.layers(); }

    /** The block of a kind at depth {@code depth} below the column's top, pure. */
    static BlockState lay(Kind kind, long seed, int x, int y, int z, int depth, double aux) {
        return switch (kind) {
            case POOL -> Blocks.SAND.defaultBlockState();
            case VENT -> depth == 0 ? Blocks.CALCITE.defaultBlockState() : Blocks.SAND.defaultBlockState();
            case SINTER -> sinter(seed, x, y, z);
            case AUFEIS -> depth == 0 && aux > .8 || RiverMath.unit(seed, x * 31L + y, z, SALT_BLOCK + 3) < .25 * aux ? Blocks.BLUE_ICE.defaultBlockState()
                    : Blocks.PACKED_ICE.defaultBlockState();
            case POND, SCAR, CUTBANK, POINTBAR -> SmallMeanderBedPainter.lay(kind, seed, x, y, z, depth, aux); // RT-25c
            case ISLAND, MIDBAR -> MultiThreadPainter.lay(kind, seed, x, y, z, depth, aux); // RT-25b
            case NONE -> null;
        };
    }

    private static PlanetModel.Sample withHeightWater(PlanetModel.Sample s, double height, double water) {
        return new PlanetModel.Sample(height, water, s.temperature(), s.moisture(), s.continental(), s.age(), s.uplift(), s.flow(),
                s.basin(), s.plate(), s.sediment(), s.currentX(), s.currentZ(), s.channelDistance(), s.riverWater(), s.fallingWater(), s.spray(), s.rapid(),
                s.upwelling(), s.productivity(), s.wetland(), s.sand());
    }
}
