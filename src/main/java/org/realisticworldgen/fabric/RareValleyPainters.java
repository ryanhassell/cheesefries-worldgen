package org.realisticworldgen.fabric;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.RiverTypes;
import org.realisticworldgen.planet.Volcanoes;
import org.realisticworldgen.planet.riverform.RiverMath;
import org.realisticworldgen.planet.riverform.RiverType;
import org.realisticworldgen.planet.riverform.WaterBodyLaw;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * RIVER-TYPES-V2 RT-23: the painter family of the rare valley forms, behind the dispatch of {@link RiverBedPainters}, and the column
 * reading the surface pass asks ({@link #read}) for what is not a wet bed block.
 *
 * <ul>
 * <li><b>T24 hanging-valley falls.</b> The fall already exists (cause {@code HANGING_VALLEY}); this adds the plunge pool at the foot of
 *     it, on the trunk's floor: the REAL ground (water surface where water stands) scoured by {@link WaterBodyLaw#plungePool} (a kernel
 *     summed along a wandering jet path, rock joints in the rim) and filled to its lowest rim, LOWERING only, plus wet moss on the dry
 *     ground within a few blocks of the water either side.</li>
 * <li><b>T25 underfit trough streams.</b> The bed is the legacy T5 bed (the L1 single-valued centreline of RT-25a has not merged: the
 *     legacy swing stays). Kettle hollows ({@link WaterBodyLaw#kettle}: 1 to 5 buried ice blocks, their union, then the fill) on the
 *     trough floor away from the channel, and glacial erratics: sparse boulders standing 1 to 3 blocks on the dry floor, at least
 *     {@link #ERRATIC_CLEAR} blocks outside the wetted width.</li>
 * <li><b>T26 river through a lava flow.</b> Where a Volcanoes lava lobe or field stands beside the channel the flow is cut back to the
 *     bank in the wetted width plus one (lowering only), the wall above is basalt (axis Y, the columnar look of vanilla basalt) and the
 *     bed is basalt and smooth basalt in patches over the legacy gravel.</li>
 * </ul>
 *
 * <p>Every answer is a pure function of (reach, arc position, lateral position, column) and the finished planet, so two chunks agree on a
 * border. {@link #read} is one set lookup on a planet or a column that holds none of these.
 */
final class RareValleyPainters {
    private RareValleyPainters() {}

    /** True: this family lays its own bed. */
    static final boolean INSTALLED = true;

    /** What the surface pass does with a column. */
    enum Kind {NONE, POOL, KETTLE, MOSS, LAVA_WALL}

    /**
     * The column as the surface pass must see it, and what to lay on it. {@code stack} is the height of an erratic boulder standing on the
     * ground (0 = none); {@code rebuild} asks the generator to rebuild the column to the sample's exact envelope.
     */
    record Reading(PlanetModel.Sample sample, Kind kind, int layers, int stack, boolean rebuild) {
        static Reading none(PlanetModel.Sample s) { return new Reading(s, Kind.NONE, 0, 0, false); }
    }

    /** Erratics stand at least this many blocks outside the wetted half width (and outside any water the sampler lays). */
    static final double ERRATIC_CLEAR = 4;
    /** Moss reaches this many blocks from the water of a pool. */
    static final int MOSS_REACH = 4;
    private static final int LATTICE = 12;
    private static final double ERRATIC_SHARE = .05;
    private static final double BAND = 45;
    private static final double TILE_HALF_MAX = 64;
    private static final int SALT_ERRATIC = 0x2E1, SALT_KETTLE = 0x2E9, SALT_MOSS = 0x2F3, SALT_BED = 0x2FB, SALT_POOL = 0x301;

    // ------------------------------------------------------------------------------------------------ the dispatch

    private static final RiverBedPainters.Painter LAVA_BED = RareValleyPainters::paintLavaBed;

    /** The painter of a type of this family: the lava-flow bed; the other types lay the legacy bed (their features come through {@link #read}). */
    static RiverBedPainters.Painter of(RiverType type) {
        return type == RiverType.LAVA_FLOW ? LAVA_BED : RiverBedPainters.LEGACY;
    }

    /** The bed of a river that cuts a lava flow: basalt and smooth basalt in patches over the legacy gravel. */
    static BlockState paintLavaBed(RiverBedPainters.Column c) {
        if (c.depth < 2) {
            double h = RiverMath.unit(c.model.seed, c.x * 31 + c.y, c.z, SALT_BED);
            if (h < .45) return Blocks.BASALT.defaultBlockState();
            if (h < .62) return Blocks.SMOOTH_BASALT.defaultBlockState();
        }
        return RiverBedPainters.legacy(c);
    }

    // ------------------------------------------------------------------------------------------------ the index

    /** A hanging-valley fall: where the jet lands (block column), the way the flow leaves, the drop and the stream's full width. */
    record FallSite(int id, int cell, double jx, double jz, double fdx, double fdz, double drop, double across) {}

    /** A kettle site on a trough floor. */
    record KettleSite(int id, int cell, double cx, double cz, double scale) {}

    /** What the planet holds of this family, built once from the finished planet. */
    static final class Index {
        final List<FallSite> falls = new ArrayList<>();
        final List<KettleSite> kettles = new ArrayList<>();
        final Map<Long, List<Object>> sites = new HashMap<>();
        final java.util.Set<Long> underfit = new java.util.HashSet<>(), lava = new java.util.HashSet<>();

        boolean any() { return !falls.isEmpty() || !kettles.isEmpty() || !underfit.isEmpty() || !lava.isEmpty(); }

        static long bucket(int x, int z) { return ((long) (x >> 6) << 32) ^ ((z >> 6) & 0xFFFFFFFFL); }

        static Index build(PlanetModel model) {
            return build(model, true);
        }

        private static Index build(PlanetModel model, boolean validateFloors) {
            Index ix = new Index();
            RiverTypes store = model.riverTypes();
            int next = 0;
            for (int slot = 0; slot < store.reachCount(); slot++) {
                int cell = store.cell(slot);
                boolean hanging = false, under = false, lavaHere = false;
                for (int k = 0; k <= 16; k++) {
                    RiverType t = store.station(slot, k);
                    hanging |= t == RiverType.HANGING_FALLS;
                    under |= t == RiverType.UNDERFIT;
                    lavaHere |= t == RiverType.LAVA_FLOW;
                }
                if (hanging) {
                    var fall = model.rivers.waterfall(cell);
                    if (fall != null && !fall.tiers().isEmpty()) {
                        int last = fall.tiers().size() - 1;
                        double length = Math.max(1, model.rivers.reachLength(cell));
                        double t = Math.min(1, fall.tiers().get(last).parameter() + model.rivers.landing(fall, last) / length);
                        double[] f = RiverTypes.frame(model, cell, t);
                        double across = Math.max(2, 2 * model.rivers.width(cell, t, 0));
                        FallSite site = new FallSite(next++, cell, f[0], f[1], f[3], -f[2], Math.max(1, fall.drop()), across);
                        ix.falls.add(site);
                        ix.sites.computeIfAbsent(bucket((int) site.jx(), (int) site.jz()), b -> new ArrayList<>()).add(site);
                    }
                }
                if (under || lavaHere) {
                    for (int k = 0; k <= 16; k++) {
                        RiverType t = store.station(slot, k);
                        if (t != RiverType.UNDERFIT && t != RiverType.LAVA_FLOW) continue;
                        double[] f = RiverTypes.frame(model, cell, k / 16.0);
                        long b = bucket((int) f[0], (int) f[1]);
                        (t == RiverType.UNDERFIT ? ix.underfit : ix.lava).add(b);
                    }
                }
                if (under) for (KettleSite site : kettleSites(model, store, slot, cell, next, validateFloors)) {
                    next++;
                    ix.kettles.add(site);
                    ix.sites.computeIfAbsent(bucket((int) site.cx(), (int) site.cz()), b -> new ArrayList<>()).add(site);
                }
            }
            return ix;
        }

        /** Kettle sites of an UNDERFIT reach: about one per 300 blocks of the underfit run, at a hashed arc position and side, on dry flat floor. */
        private static List<KettleSite> kettleSites(PlanetModel model, RiverTypes store, int slot, int cell, int firstId, boolean validateFloors) {
            List<KettleSite> out = new ArrayList<>();
            int first = -1, lastK = -1;
            for (int k = 0; k <= 16; k++) if (store.station(slot, k) == RiverType.UNDERFIT) { if (first < 0) first = k; lastK = k; }
            double length = model.rivers.reachLength(cell), run = Math.max(0, (lastK - first) / 16.0 * length);
            int n = (int) Math.floor(run / 300 + RiverMath.unit(model.seed, cell, 1, SALT_KETTLE));
            for (int i = 0; i < n; i++) {
                double t = (first + (lastK - first) * RiverMath.unit(model.seed, cell, 10 + i, SALT_KETTLE)) / 16.0;
                double side = RiverMath.unit(model.seed, cell, 30 + i, SALT_KETTLE) < .5 ? -1 : 1;
                double half = model.rivers.width(cell, t, 0);
                double off = side * (half + 10 + 28 * RiverMath.unit(model.seed, cell, 50 + i, SALT_KETTLE));
                double[] f = RiverTypes.frame(model, cell, t);
                double cx = f[0] + f[2] * off, cz = f[1] + f[3] * off;
                if (validateFloors && !dryFlat(model, (int) Math.floor(cx), (int) Math.floor(cz))) continue;
                out.add(new KettleSite(firstId + out.size(), cell, cx, cz, 4 + 5 * RiverMath.unit(model.seed, cell, 70 + i, SALT_KETTLE)));
            }
            return out;
        }

        /** Dry ground with little relief within 8 blocks (a floor, not a wall). */
        private static boolean dryFlat(PlanetModel model, int x, int z) {
            double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
            for (int j = -8; j <= 8; j += 4) for (int i = -8; i <= 8; i += 4) {
                var c = model.column(x + i, z + j);
                if (Double.isFinite(c.water()) || c.channelDistance() < 2.5) return false;
                lo = Math.min(lo, c.height());
                hi = Math.max(hi, c.height());
            }
            return hi - lo <= 4;
        }
    }

    // A distant column needs only the river frames. Include every proposed kettle before
    // the expensive 5x5 ground test. The exact index is a subset in the same buckets.
    // Provisional IDs must never reach basin caches or the ID-seeded kettle generator.
    private static final class Coverage {
        private final Index outside = new Index();
        private final java.util.Set<Long> basins;
        private volatile Index resolved;

        Coverage(PlanetModel model) {
            var candidates = Index.build(model, false);
            outside.lava.addAll(candidates.lava);
            outside.underfit.addAll(candidates.underfit);
            basins = new java.util.HashSet<>(candidates.sites.keySet());
        }

        Index at(PlanetModel model, int x, int z) {
            Index ready = resolved;
            if (ready != null) return ready;
            // Same neighbourhood as basinNear, including falls, negative buckets and chunk edges.
            if (!near(basins, x, z)) return outside;
            // Let the existing memo publish the complete, ordered inventory. Do not hold a
            // lock across column reads: a tile wait may run another terrain job on this worker.
            ready = index(model);
            resolved = ready;
            return ready;
        }
    }

    private static Index indexAt(PlanetModel model, int x, int z) {
        Coverage coverage = model.riverTypes().memo("rare.coverage", () -> new Coverage(model));
        return coverage.at(model, x, z);
    }

    static Index index(PlanetModel model) {
        return model.riverTypes().memo("rare.index", () -> Index.build(model));
    }

    // ------------------------------------------------------------------------------------------------ the basins (T24 pools, T25 kettles)

    /** A scoured window: per column the metres lowered, the water it stands to where it is newly wet (NaN otherwise), and the moss ring. */
    static final class Basin {
        final int x0, z0, w, h;
        final float[] scour;
        final double[] water;
        final boolean[] moss;
        /** The spray of the fall's foot on dry ground (0 = none): the model's spray field, read by the spray accents like a waterfall's. */
        final float[] spray;
        boolean empty = true;

        Basin(int x0, int z0, int w, int h) {
            this.x0 = x0;
            this.z0 = z0;
            this.w = w;
            this.h = h;
            scour = new float[w * h];
            water = new double[w * h];
            moss = new boolean[w * h];
            spray = new float[w * h];
            java.util.Arrays.fill(water, Double.NaN);
        }

        int at(int x, int z) {
            int i = x - x0, j = z - z0;
            return i < 0 || j < 0 || i >= w || j >= h ? -1 : j * w + i;
        }
    }

    /** The tile of the real ground round (cx, cz): the water surface where water stands, else the ground. */
    private static float[] tile(PlanetModel model, int x0, int z0, int n, PlanetModel.Sample[] raws) {
        float[] tile = new float[n * n];
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) {
            var c = model.column(x0 + i, z0 + j);
            raws[j * n + i] = c;
            tile[j * n + i] = (float) (Double.isFinite(c.water()) && c.water() > c.height() ? c.water() : c.height());
        }
        return tile;
    }

    private static Basin basinOf(PlanetModel model, WaterBodyLaw.Result res, int x0, int z0, int n, float[] tile, PlanetModel.Sample[] raws) {
        Basin b = new Basin(x0 + res.ox, z0 + res.oz, res.w, res.h);
        for (int j = 0; j < res.h; j++) for (int i = 0; i < res.w; i++) {
            int k = j * res.w + i, t = (res.oz + j) * n + res.ox + i;
            var raw = raws[t];
            if (Double.isFinite(raw.fallingWater())) continue; // the sheet of the fall is the sampler's
            double scour = tile[t] - res.ground[k];
            if (scour < .05) continue;
            b.scour[k] = (float) Math.min(WaterBodyLaw.MAX_FEATURE, scour);
            b.empty = false;
            boolean wetBefore = Double.isFinite(raw.water()) && raw.water() > raw.height();
            if (!wetBefore && res.wet(k)) b.water[k] = res.level[k];
        }
        return b;
    }

    /** The plunge pool of a fall, built on the first column that asks. */
    static Basin fallBasin(PlanetModel model, FallSite site) {
        return model.riverTypes().memo(Map.of("rare.fall", site.id()), () -> buildFall(model, site));
    }

    static Basin buildFall(PlanetModel model, FallSite s) {
        int half = (int) Math.min(TILE_HALF_MAX, Math.ceil(s.across() * 4) + 12), n = 2 * half + 1;
        int x0 = (int) Math.floor(s.jx()) - half, z0 = (int) Math.floor(s.jz()) - half;
        PlanetModel.Sample[] raws = new PlanetModel.Sample[n * n];
        float[] tile = tile(model, x0, z0, n, raws);
        // PROVISIONAL: the unit discharge from the stream's width (a tributary of a hanging valley is a small stream): q = .18 x width.
        double q = .18 * s.across();
        var res = WaterBodyLaw.plungePool(tile, n, n, s.jx() - x0, s.jz() - z0, s.fdx(), s.fdz(), s.drop(), q, s.across(), model.seed ^ (0x5D1L * (s.cell() + 1)));
        Basin b = basinOf(model, res, x0, z0, n, tile, raws);
        // wet moss: dry ground within MOSS_REACH of water, near the jet, in a hashed patch
        for (int j = 0; j < b.h; j++) for (int i = 0; i < b.w; i++) {
            int x = b.x0 + i, z = b.z0 + j, k = j * b.w + i;
            var raw = raws[(z - z0) * n + (x - x0)];
            if (Double.isFinite(raw.water()) && raw.water() > raw.height()) continue;
            if (Math.hypot(x + .5 - s.jx(), z + .5 - s.jz()) > 12 + .5 * s.across()) continue;
            if (!wetWithin(raws, n, x - x0, z - z0, MOSS_REACH, b, x0, z0)) continue;
            b.moss[k] = Noise.value(model.seed ^ 0x3055L, x / 3.0, 0, z / 3.0) * .5 + .5 < .62;
        }
        // spray emitter: the foot of the fall throws spray over the dry ground round the jet, strongest at the plunge, fading to the field's threshold
        double reach = SPRAY_REACH + .5 * s.across();
        for (int j = 0; j < b.h; j++) for (int i = 0; i < b.w; i++) {
            int x = b.x0 + i, z = b.z0 + j, k = j * b.w + i;
            var raw = raws[(z - z0) * n + (x - x0)];
            if (Double.isFinite(raw.water()) || Double.isFinite(raw.fallingWater()) || !Double.isNaN(b.water[k])) continue;
            double d = Math.hypot(x + .5 - s.jx(), z + .5 - s.jz());
            if (d < reach) b.spray[k] = (float) sprayAt(d / reach);
        }
        return b;
    }

    /** Spray reaches this many blocks (plus half the stream's width) from the jet. */
    static final double SPRAY_REACH = 6;

    /** The spray of the fall's foot at {@code frac} (0..1) of its reach: .65 at the jet, falling to just over the field's .15 threshold at the edge. Pure. */
    static double sprayAt(double frac) {
        return .15 + .5 * (1 - Math.max(0, Math.min(1, frac)));
    }

    private static boolean wetWithin(PlanetModel.Sample[] raws, int n, int tx, int tz, int r, Basin b, int x0, int z0) {
        for (int j = -r; j <= r; j++) for (int i = -r; i <= r; i++) {
            if (i * i + j * j > r * r) continue;
            int ax = tx + i, az = tz + j;
            if (ax < 0 || az < 0 || ax >= n || az >= n) continue;
            var c = raws[az * n + ax];
            if (Double.isFinite(c.water()) && c.water() > c.height()) return true;
            int k = b.at(x0 + ax, z0 + az);
            if (k >= 0 && !Double.isNaN(b.water[k])) return true;
        }
        return false;
    }

    /** The kettle hollow of a site, built on the first column that asks. */
    static Basin kettleBasin(PlanetModel model, KettleSite site) {
        return model.riverTypes().memo(Map.of("rare.kettle", site.id()), () -> buildKettle(model, site));
    }

    static Basin buildKettle(PlanetModel model, KettleSite s) {
        int half = (int) Math.min(TILE_HALF_MAX, Math.ceil(s.scale() * 6) + 12), n = 2 * half + 1;
        int x0 = (int) Math.floor(s.cx()) - half, z0 = (int) Math.floor(s.cz()) - half;
        PlanetModel.Sample[] raws = new PlanetModel.Sample[n * n];
        float[] tile = tile(model, x0, z0, n, raws);
        var res = WaterBodyLaw.kettle(tile, n, n, s.cx() - x0, s.cz() - z0, s.scale(), model.seed ^ (0x7E3L * (s.cell() + 1)) ^ s.id());
        return basinOf(model, res, x0, z0, n, tile, raws);
    }

    private static Basin basinNear(PlanetModel model, Index ix, int x, int z, boolean[] kettleOut) {
        for (int bz = -1; bz <= 1; bz++) for (int bx = -1; bx <= 1; bx++) {
            List<Object> list = ix.sites.get(Index.bucket(x + 64 * bx, z + 64 * bz));
            if (list == null) continue;
            for (Object o : list) {
                Basin b;
                boolean kettle = o instanceof KettleSite;
                if (kettle) {
                    var ks = (KettleSite) o;
                    if (Math.abs(x - ks.cx()) > TILE_HALF_MAX || Math.abs(z - ks.cz()) > TILE_HALF_MAX) continue;
                    b = kettleBasin(model, ks);
                } else {
                    var fs = (FallSite) o;
                    if (Math.abs(x - fs.jx()) > TILE_HALF_MAX || Math.abs(z - fs.jz()) > TILE_HALF_MAX) continue;
                    b = fallBasin(model, fs);
                }
                if (b.empty) continue;
                int k = b.at(x, z);
                if (k >= 0 && (b.scour[k] > 0 || b.moss[k] || b.spray[k] > 0)) {
                    kettleOut[0] = kettle;
                    return b;
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------------------------------------ erratics (T25)

    /** One glacial erratic: a lump of rock on the dry floor, its centre, half extents, bearing, height and radius noise seed. */
    record Erratic(double cx, double cz, double a, double b, double bearing, int height, long seed) {
        /** Blocks of rock standing over the ground at the column (0 = none): a lump whose rim is bent by a hashed noise, never an ellipse. */
        int heightAt(int x, int z) {
            double dx = x + .5 - cx, dz = z + .5 - cz, c = Math.cos(bearing), s = Math.sin(bearing);
            double u = (dx * c + dz * s) / a, v = (-dx * s + dz * c) / b;
            double theta = Math.atan2(v, u);
            double bend = 1 + .32 * Noise.value(seed, Math.cos(theta) * 1.7 + 3, 0, Math.sin(theta) * 1.7 + 3);
            double d = Math.hypot(u, v) / bend;
            if (d >= 1) return 0;
            return (int) Math.min(height, Math.round(height * (1 - d * d) + .35));
        }
    }

    private static final Erratic NO_ERRATIC = new Erratic(0, 0, 1, 1, 0, 0, 0);

    /** The erratic of a lattice cell, or the empty one; decided once per cell from the reach it lies beside. */
    static Erratic erraticOf(PlanetModel model, int lx, int lz) {
        return model.riverTypes().memo(Map.of("rare.erratic", ((long) lx << 32) ^ (lz & 0xFFFFFFFFL)), () -> buildErratic(model, lx, lz));
    }

    private static Erratic buildErratic(PlanetModel model, int lx, int lz) {
        if (RiverMath.unit(model.seed, lx, lz, SALT_ERRATIC) >= ERRATIC_SHARE) return NO_ERRATIC;
        double cx = (lx + .15 + .7 * RiverMath.unit(model.seed, lx, lz, SALT_ERRATIC + 1)) * LATTICE;
        double cz = (lz + .15 + .7 * RiverMath.unit(model.seed, lx, lz, SALT_ERRATIC + 2)) * LATTICE;
        int x = (int) Math.floor(cx), z = (int) Math.floor(cz);
        var at = RiverTypes.whereWithin(model, x, z, 60);
        if (at == null || model.riverTypes().at(at.cell(), at.t()) != RiverType.UNDERFIT) return NO_ERRATIC;
        double half = model.rivers.width(at.cell(), at.t(), 0), u = Math.abs(RiverTypes.lateral(model, at.cell(), at.t(), x, z));
        if (u < half + ERRATIC_CLEAR + 3 || u > half + BAND) return NO_ERRATIC;
        double r = Math.exp(Math.log(2.0) + .35 * gauss(model.seed, lx, lz));
        r = Math.max(1.2, Math.min(4.2, r));
        double elong = 1 + .8 * RiverMath.unit(model.seed, lx, lz, SALT_ERRATIC + 4);
        int height = Math.max(1, Math.min(3, (int) Math.round(.6 * r + .4)));
        Erratic e = new Erratic(cx, cz, r * elong, r / elong, Math.PI * RiverMath.unit(model.seed, lx, lz, SALT_ERRATIC + 5), height, model.seed ^ (lx * 73856093L) ^ (lz * 19349663L));
        // dry, off the channel and not on a wall: every column the lump covers (and the ring round it) must be dry floor outside the wetted width
        int reach = (int) Math.ceil(Math.max(e.a(), e.b())) + 2;
        double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
        for (int j = -reach; j <= reach; j += 2) for (int i = -reach; i <= reach; i += 2) {
            var c = model.column(x + i, z + j);
            if (Double.isFinite(c.water()) || c.channelDistance() < 2.5) return NO_ERRATIC;
            lo = Math.min(lo, c.height());
            hi = Math.max(hi, c.height());
        }
        return hi - lo <= 3 ? e : NO_ERRATIC;
    }

    private static double gauss(long seed, int a, int b) {
        double u1 = Math.max(1e-9, RiverMath.unit(seed, a, b, SALT_ERRATIC + 7)), u2 = RiverMath.unit(seed, a, b, SALT_ERRATIC + 8);
        return Math.sqrt(-2 * Math.log(u1)) * Math.cos(2 * Math.PI * u2);
    }

    /** Blocks of erratic rock standing on the dry ground of the column (0 = none). */
    static int erraticStack(PlanetModel model, int x, int z) {
        int best = 0;
        int lx0 = Math.floorDiv(x - 6, LATTICE), lx1 = Math.floorDiv(x + 6, LATTICE), lz0 = Math.floorDiv(z - 6, LATTICE), lz1 = Math.floorDiv(z + 6, LATTICE);
        for (int lz = lz0; lz <= lz1; lz++) for (int lx = lx0; lx <= lx1; lx++) {
            Erratic e = erraticOf(model, lx, lz);
            if (e.height() > 0) best = Math.max(best, e.heightAt(x, z));
        }
        return best;
    }

    /** The erratic block at height {@code level} (0 = lowest) of a stack, pure. */
    static BlockState erraticBlock(long seed, int x, int y, int z) {
        double h = RiverMath.unit(seed, x * 31 + y, z, SALT_ERRATIC + 9);
        return h < .55 ? Blocks.GRANITE.defaultBlockState() : h < .82 ? Blocks.ANDESITE.defaultBlockState() : Blocks.STONE.defaultBlockState();
    }

    // ------------------------------------------------------------------------------------------------ the reading

    private static boolean near(java.util.Set<Long> set, int x, int z) {
        if (set.isEmpty()) return false;
        for (int bz = -1; bz <= 1; bz++) for (int bx = -1; bx <= 1; bx++) if (set.contains(Index.bucket(x + 64 * bx, z + 64 * bz))) return true;
        return false;
    }

    /** The reading of a sampler column ({@code s} may already be another family's reading). */
    static Reading read(PlanetModel model, PlanetModel.Sample s, int x, int z) {
        Index ix = indexAt(model, x, z);
        if (!ix.any()) return Reading.none(s);
        if (!ix.sites.isEmpty()) {
            boolean[] kettle = new boolean[1];
            Basin b = basinNear(model, ix, x, z, kettle);
            if (b != null) {
                int k = b.at(x, z);
                if (b.scour[k] > 0) {
                    double h = s.height() - b.scour[k];
                    double wet = b.water[k];
                    boolean newlyWet = !Double.isNaN(wet);
                    var out = withSpray(withHeightWater(s, h, newlyWet ? wet : s.water()), b.spray[k]);
                    return new Reading(out, newlyWet ? (kettle[0] ? Kind.KETTLE : Kind.POOL) : Kind.NONE, 2, 0, true);
                }
                if (b.moss[k] && !Double.isFinite(s.water())) return new Reading(withSpray(s, b.spray[k]), Kind.MOSS, 1, 0, false);
                if (b.spray[k] > 0 && !Double.isFinite(s.water())) return new Reading(withSpray(s, b.spray[k]), Kind.NONE, 0, 0, false);
            }
        }
        if (near(ix.lava, x, z) && s.channelDistance() >= .5 && Double.isFinite(s.riverWater())) {
            var lava = lavaWall(model, s, x, z);
            if (lava != null) return lava;
        }
        if (near(ix.underfit, x, z) && !Double.isFinite(s.water()) && s.channelDistance() >= 2.5) {
            int stack = erraticStack(model, x, z);
            if (stack > 0) return new Reading(s, Kind.NONE, 0, stack, false);
        }
        return Reading.none(s);
    }

    /** How far along the channel (blocks, each side) the lava bank looks for the ends of its run: the bank fades out over this reach. */
    static final double LAVA_FADE = 16, LAVA_FADE_STEP = 4;
    /** The bank's widest and narrowest reach beyond the wetted half width, in blocks; the noise picks a width between them per column. */
    static final double LAVA_BAND_MIN = 1, LAVA_BAND_MAX = 4;
    private static final int SALT_BAND = 0x30B;

    /**
     * The width of the lava bank beyond the wetted half width, from the share of the run that stands within {@link #LAVA_FADE} blocks
     * either side ({@code coverage} 0..1: 1 inside a run, falling to 0 over the fade past the run's ends) and a unit {@code noise}
     * (0..1) for the column. Pure: 0 with no coverage, otherwise {@link #LAVA_BAND_MIN} to {@link #LAVA_BAND_MAX} scaled by the smoothed coverage.
     */
    static double lavaBand(double coverage, double noise) {
        double c = Noise.smooth(Math.max(0, Math.min(1, coverage)));
        return c * (LAVA_BAND_MIN + (LAVA_BAND_MAX - LAVA_BAND_MIN) * Math.max(0, Math.min(1, noise)));
    }

    /** The share (0..1) of stations within {@link #LAVA_FADE} blocks either side of {@code t} that are LAVA_FLOW (so a run's end is a ramp, not a station step). */
    private static double lavaCoverage(PlanetModel model, int cell, double t) {
        double len = Math.max(1, model.rivers.reachLength(cell));
        int hit = 0, n = 0;
        for (double d = -LAVA_FADE; d <= LAVA_FADE + 1e-9; d += LAVA_FADE_STEP, n++) {
            double u = t + d / len;
            // past either end of the reach the bank fades too (the next reach is another reach's bank): no flat square end at a join
            if (u >= 0 && u <= 1 && model.riverTypes().at(cell, u) == RiverType.LAVA_FLOW) hit++;
        }
        return hit / (double) n;
    }

    /** The bank of a lava flow: the flow cut back to the bank in the wetted width plus one, basalt above (a ragged band that fades at the run's ends). Lowering only. */
    private static Reading lavaWall(PlanetModel model, PlanetModel.Sample s, int x, int z) {
        var at = RiverTypes.whereWithin(model, x, z, 3.5);
        if (at == null) return null;
        double coverage = lavaCoverage(model, at.cell(), at.t());
        if (coverage <= 0) return null;
        var place = model.volcanoes.place(x, z);
        if (place == null || place.part() != Volcanoes.Part.LOBE && place.part() != Volcanoes.Part.FIELD) return null;
        double half = model.rivers.width(at.cell(), at.t(), 0), out = Math.abs(RiverTypes.lateral(model, at.cell(), at.t(), x, z)) - half;
        // a coarse wander of the edge (about 7 blocks) plus a per-column jitter, so the edge is neither parallel to the channel nor straight
        // (value noise rarely leaves +-.5, so it is scaled up to spread the width over the whole 1..4 range)
        double wander = 1.6 * Noise.value(model.seed ^ SALT_BAND, x / 6.0, 0, z / 6.0) + .6 * Noise.value(model.seed ^ (SALT_BAND + 1), x / 2.5, 0, z / 2.5) + .3 * (2 * RiverMath.unit(model.seed, x, z, SALT_BAND) - 1);
        double noise = Math.max(0, Math.min(1, .5 + .5 * wander));
        if (out > lavaBand(coverage, noise)) return null;
        double bank = s.riverWater() + 1;
        if (out <= 1 && s.height() > bank) return new Reading(withHeightWater(s, bank, s.water()), Kind.LAVA_WALL, 2, 0, true);
        return new Reading(s, Kind.LAVA_WALL, 2, 0, false);
    }

    // ------------------------------------------------------------------------------------------------ blocks

    /** The block of a kind at depth {@code depth} below the column's top, pure. */
    static BlockState lay(Kind kind, long seed, int x, int y, int z, int depth) {
        double h = RiverMath.unit(seed, x * 31 + y, z, SALT_POOL);
        return switch (kind) {
            case POOL -> depth == 0 ? (h < .5 ? Blocks.GRAVEL : h < .85 ? Blocks.COBBLESTONE : Blocks.MOSSY_COBBLESTONE).defaultBlockState() : Blocks.GRAVEL.defaultBlockState();
            case KETTLE -> depth == 0 ? (h < .45 ? Blocks.GRAVEL : h < .8 ? Blocks.SAND : Blocks.CLAY).defaultBlockState() : (h < .5 ? Blocks.GRAVEL : Blocks.SAND).defaultBlockState();
            case MOSS -> Blocks.MOSS_BLOCK.defaultBlockState();
            case LAVA_WALL -> (h < .22 ? Blocks.SMOOTH_BASALT : Blocks.BASALT).defaultBlockState();
            case NONE -> null;
        };
    }

    /** The sample with its spray raised to at least {@code spray} (the sample itself when it already has that much). */
    static PlanetModel.Sample withSpray(PlanetModel.Sample s, double spray) {
        if (!(spray > s.spray())) return s;
        return new PlanetModel.Sample(s.height(), s.water(), s.temperature(), s.moisture(), s.continental(), s.age(), s.uplift(), s.flow(),
                s.basin(), s.plate(), s.sediment(), s.currentX(), s.currentZ(), s.channelDistance(), s.riverWater(), s.fallingWater(), spray, s.rapid(),
                s.upwelling(), s.productivity(), s.wetland(), s.sand());
    }

    private static PlanetModel.Sample withHeightWater(PlanetModel.Sample s, double height, double water) {
        return new PlanetModel.Sample(height, water, s.temperature(), s.moisture(), s.continental(), s.age(), s.uplift(), s.flow(),
                s.basin(), s.plate(), s.sediment(), s.currentX(), s.currentZ(), s.channelDistance(), s.riverWater(), s.fallingWater(), s.spray(), s.rapid(),
                s.upwelling(), s.productivity(), s.wetland(), s.sand());
    }
}
