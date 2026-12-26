package org.realisticworldgen.client.clouds.style.a;

import org.realisticworldgen.client.clouds.CumulusInstance;
import org.realisticworldgen.client.clouds.DeckField;
import org.realisticworldgen.client.clouds.RainShaft;
import org.realisticworldgen.client.clouds.StormVolume;
import org.realisticworldgen.planet.atmosphere.AtmosMath;
import org.realisticworldgen.planet.atmosphere.CellShape;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.SplittableRandom;
import java.util.concurrent.atomic.AtomicLong;

/**
 * One object of style A's column model (CLOUD-RENDERER.md 1.3, 2.2, task CR11): a cumulus, a convective storm or a deck
 * tile, evaluated per cell column into solid vertical spans of layers.
 *
 * <p>The three kinds read their geometry from the shared envelopes, never from private copies: {@link CumulusInstance}
 * for the cumulus, {@link StormVolume} and {@link RainShaft} for the storm, {@link DeckField} for the deck. Only the look
 * is style A's own: the cumulus dome lobes, the squircle tiers, the anvil's underside thinning toward its rim and the
 * shelf cloud on the leading arc.
 *
 * <p>A span list is sorted, disjoint and non-touching, in layer indices above {@link #y0}. Every column of a cumulus or a
 * storm tower starts at its floor (a flat base), except a storm column under its rain core, whose floor is lowered in
 * steps. Every column is computed once, when the envelope is built, into a dense grid over its bounding box, so a built
 * envelope is read-only and can be shared by the worker thread and the render thread.
 *
 * <p>Pure: it imports only {@code java.*} and the planet's atmosphere package.
 */
public abstract class StyleAEnvelope {
    /** Object kinds, used for the shading parameters and by the mesher's tests. */
    public static final int KIND_CUMULUS = 0;
    public static final int KIND_STORM = 1;
    public static final int KIND_DECK = 2;

    /**
     * WX-8: how the base of a cloud darkens with the cloud above it. A bottom face under {@code d} blocks of cloud (less the
     * object's depth offset) keeps the fraction {@code (1 - occlusion) + occlusion exp(-d / ambScale)} of the ambient light, so
     * the floor, the fraction a base keeps under very deep cloud, is {@code 1 - occlusion}. Decks and storms darken on the
     * scale of real cloud (a stratocumulus base about 0.7 of a sunlit top, a nimbostratus base about 0.25, a cumulonimbus
     * base about 0.15 at noon); before WX-8 a deck's scale was 9 blocks, so every thick deck had one light-grey base. Fair
     * cumulus keeps its old numbers (the clear-sky look is guarded to 2/255).
     */
    static final double DECK_AMB_SCALE = 70, DECK_OCCLUSION = 0.78;
    static final double CUMULUS_AMB_SCALE = 50, CUMULUS_OCCLUSION = 0.45;
    static final double STORM_AMB_SCALE = 90, STORM_OCCLUSION = 0.74;

    /** The coarsest level a style A object may use. */
    public static final int MAX_LOD = 4;

    /** A dense grid larger than this many columns is refused (counted), so a bad input cannot exhaust memory. */
    public static final int MAX_GRID_COLUMNS = 1 << 22;

    /** Envelopes refused or repaired since the process started (non-finite input, or a grid over {@link #MAX_GRID_COLUMNS}). */
    private static final AtomicLong REFUSED = new AtomicLong();

    static final int[] EMPTY = new int[0];

    /** Salt for the shelf and anvil wobble phases, per object id. */
    private static final long SALT_PHASE = 0x5148_0A11L;
    private static final long SALT_TIER = 0x5449_4552L;
    private static final long SALT_TURRET = 0x5452_5254L;
    static final long SALT_SCUD = 0x5343_5544L;

    final int kind;
    final int lod;
    /** Cell size of this object's level, in blocks (12 · 2^lod). */
    final double cell;
    /** Layer height of this object's level, in blocks (min(32, 4 · 2^lod)). */
    final double layer;
    /** Origin of the layer indices, in absolute Y. */
    final double y0;
    /** Bounding box in world blocks, horizontal. */
    final double minX, minZ, maxX, maxZ;
    /** Top of the object in absolute Y: nothing above it is solid. */
    final double topY;
    /** Blocks of cloud above a face over which the base darkens (the occlusion scale). */
    final double ambScale;
    /** How much of the ambient light a face under very deep cloud loses (0 none, 1 all). */
    final double occlusion;
    /** Cloud depth above a face that counts as none for occlusion. */
    final double depthOffset;
    /** Blocks of cloud that cut the key light by 1/e. */
    final double lambda;
    /** Extra factor on bottom faces (thick storm cloud is dark underneath). */
    final double bottomDark;
    /** How far the light march looks for shadowing cloud, in blocks, before the cell's own exit distance. */
    final double maxPath;

    private int i0, k0, ni, nk;
    private int[][] grid;

    StyleAEnvelope(int kind, int lod, double y0, double topY, double minX, double minZ, double maxX, double maxZ,
                   double ambScale, double occlusion, double depthOffset, double lambda, double bottomDark,
                   double maxPath) {
        this.kind = kind;
        this.lod = Math.max(0, Math.min(MAX_LOD, lod));
        this.cell = StyleAMesher.cellSize(this.lod);
        this.layer = StyleAMesher.layerSize(this.lod);
        this.y0 = y0;
        this.topY = topY;
        this.minX = minX;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxZ = maxZ;
        this.ambScale = ambScale;
        this.occlusion = occlusion;
        this.depthOffset = depthOffset;
        this.lambda = lambda;
        this.bottomDark = bottomDark;
        this.maxPath = maxPath;
    }

    /** The object kind, one of {@link #KIND_CUMULUS}, {@link #KIND_STORM} and {@link #KIND_DECK}. */
    public final int kind() {
        return kind;
    }

    /** The level of detail of this object, 0 (12-block cells) to {@link #MAX_LOD}. */
    public final int lod() {
        return lod;
    }

    /** Cell size of this object in blocks. */
    public final double cellSize() {
        return cell;
    }

    /** Layer height of this object in blocks. */
    public final double layerSize() {
        return layer;
    }

    /** Bottom of the layer index origin, absolute Y. Span indices count layers above it. */
    public final double originY() {
        return y0;
    }

    /** Top of the object, absolute Y. */
    public final double topY() {
        return topY;
    }

    /** West edge of the bounding box, blocks. */
    public final double minX() {
        return minX;
    }

    /** North edge of the bounding box, blocks. */
    public final double minZ() {
        return minZ;
    }

    /** East edge of the bounding box, blocks. */
    public final double maxX() {
        return maxX;
    }

    /** South edge of the bounding box, blocks. */
    public final double maxZ() {
        return maxZ;
    }

    /**
     * The spans of the column whose cell index is {@code (i, k)} at this object's cell size: pairs {@code [lo, hi)} of
     * layer indices above {@link #originY()}, sorted, disjoint and non-touching. Empty when the column holds no cloud.
     * A column outside the bounding box has no spans.
     */
    public final int[] spans(long i, long k) {
        if (grid == null || i < i0 || i >= i0 + ni || k < k0 || k >= k0 + nk) {
            return EMPTY;
        }
        return grid[(int) (i - i0) * nk + (int) (k - k0)];
    }

    /** The dense grid's first cell index in x and z and its size in columns (CM-4: a cumulus target is read off it). */
    final int gridI0() { return i0; }

    final int gridK0() { return k0; }

    final int gridNi() { return ni; }

    final int gridNk() { return nk; }

    /** The cell index that contains the horizontal position {@code x}, at this object's cell size. */
    public final long cellIndex(double x) {
        return (long) Math.floor(x / cell);
    }

    /** True when the point lies inside the object's solid: the column's spans cover its layer. */
    public final boolean occupied(double x, double y, double z) {
        if (x < minX || x > maxX || z < minZ || z > maxZ || y < y0 || y > topY) {
            return false;
        }
        int[] s = spans(cellIndex(x), cellIndex(z));
        if (s.length == 0) {
            return false;
        }
        double l = (y - y0) / layer;
        for (int j = 0; j < s.length; j += 2) {
            if (l >= s[j] && l < s[j + 1]) {
                return true;
            }
        }
        return false;
    }

    /**
     * Computes the spans of one column centred at the absolute horizontal position (x, z). Called only while the dense
     * grid is built; it must not depend on any other state.
     */
    abstract int[] compute(double x, double z);

    /** Validate the bounds once, including for thickness-only targets. */
    final boolean sizeGrid() {
        double loD = Math.floor(minX / cell), hiD = Math.floor(maxX / cell);
        double kloD = Math.floor(minZ / cell), khiD = Math.floor(maxZ / cell);
        double cols = (hiD - loD + 1) * (khiD - kloD + 1);
        if (!(cols >= 1 && cols <= MAX_GRID_COLUMNS)) {
            REFUSED.incrementAndGet();
            return false;
        }
        long lo = (long) loD, hi = (long) hiD, klo = (long) kloD, khi = (long) khiD;
        if (hi < lo || khi < klo) {
            REFUSED.incrementAndGet();
            return false;
        }
        i0 = (int) lo;
        k0 = (int) klo;
        ni = (int) (hi - lo + 1);
        nk = (int) (khi - klo + 1);
        return true;
    }

    /**
     * Fills the dense grid over the bounding box, once. Returns this object, or {@code null} when the grid would be over
     * {@link #MAX_GRID_COLUMNS} columns (the object is then refused and counted).
     */
    final StyleAEnvelope build() {
        if (!sizeGrid()) return null;
        int[][] g = new int[ni * nk][];
        for (int a = 0; a < ni; a++) {
            for (int b = 0; b < nk; b++) {
                double x = (i0 + a + 0.5) * cell, z = (k0 + b + 0.5) * cell;
                int[] s = compute(x, z);
                g[a * nk + b] = s.length == 0 ? EMPTY : s;
            }
        }
        grid = g;
        return this;
    }

    /** The first span list of a column is never shorter than two entries; this checks the invariant for tests. */
    static boolean wellFormed(int[] s) {
        if (s.length % 2 != 0) {
            return false;
        }
        for (int j = 0; j < s.length; j += 2) {
            if (!(s[j] < s[j + 1])) {
                return false;
            }
            if (j + 2 < s.length && !(s[j + 1] < s[j + 2])) {
                return false;
            }
        }
        return true;
    }

    /** Envelopes refused or repaired since the process started. */
    public static long refused() {
        return REFUSED.get();
    }

    // ---- factories -----------------------------------------------------------------------------------------------

    /**
     * A cumulus cloud starts compact and widens as
     * its quantised depth increases (CLOUD-RENDERER 1.9). Returns {@code null} for a
     * non-finite or empty instance, which is counted.
     */
    public static StyleAEnvelope cumulus(CumulusInstance c, int lod) {
        Cumulus profile = cumulusProfile(c, lod);
        return profile == null ? null : profile.build();
    }

    static Cumulus cumulusProfile(CumulusInstance c, int lod) {
        if (!(Double.isFinite(c.x()) && Double.isFinite(c.z()) && Double.isFinite(c.radius()) && Double.isFinite(c.depth())
                && Double.isFinite(c.baseY()) && Double.isFinite(c.growth()))) {
            REFUSED.incrementAndGet();
            return null;
        }
        double r = Math.max(1, Math.min(10_000, c.radius()));
        double depth = Math.max(0, Math.min(10_000, c.depth())) * clamp01(c.growth());
        if (!(depth > 0)) {
            return null;
        }
        // A young thermal rises before it spreads. The depth curve stays monotone,
        // adds at most six blocks early on, and never exceeds the mature thickness.
        double young = 1 - AtmosMath.smooth(depth / 24);
        double crown = Math.min(Math.min(c.depth(), 10_000), depth * (1 + .92 * young));
        return new Cumulus(c, r, crown, lod, 1 - .28 * young);
    }

    /**
     * A convective storm at true scale. Its LOD is one level coarser than a cumulus at the same distance (style A's
     * rule), so the caller passes the cumulus level for the storm's nearest point and this factory adds the one level.
     * Returns {@code null} for a non-finite storm, which is counted.
     */
    public static StyleAEnvelope storm(StormVolume s, double groundY, int cumulusLod) {
        return storm(s, groundY, cumulusLod, null, false);
    }

    static StyleAEnvelope storm(StormVolume s, double groundY, int cumulusLod, SupercellProfile profile, boolean commanded) {
        if (!Double.isFinite(groundY)) {
            REFUSED.incrementAndGet();
            return null;
        }
        RainShaft shaft = RainShaft.of(s, groundY, 0);
        return new Storm(s, shaft, Math.min(MAX_LOD, cumulusLod + 1), profile, commanded).build();
    }

    /**
     * Merges the span {@code [lo, hi)} into the sorted span list {@code out[0..n)} (at most three spans, so {@code out}
     * needs six entries) and returns the new count. Touching and overlapping spans merge, so the result stays disjoint
     * and non-touching.
     */
    static int union(int[] out, int n, int lo, int hi) {
        if (hi <= lo) {
            return n;
        }
        int pairs = n / 2 + 1;
        int[][] all = new int[pairs][];
        int m = 0;
        for (int j = 0; j < n; j += 2) {
            all[m++] = new int[] {out[j], out[j + 1]};
        }
        all[m++] = new int[] {lo, hi};
        Arrays.sort(all, 0, m, (a, b) -> Integer.compare(a[0], b[0]));
        int w = 0;
        for (int i = 0; i < m; i++) {
            int a = all[i][0], b = all[i][1];
            if (w > 0 && a <= out[w - 1]) {
                out[w - 1] = Math.max(out[w - 1], b);
            } else {
                out[w++] = a;
                out[w++] = b;
            }
        }
        return w;
    }

    /**
     * A tile of a deck: the deck's underside lumps over the rectangle {@code [minX, maxX] × [minZ, maxZ]}, in world
     * blocks. {@code driftX} and {@code driftZ} are the layer's accumulated drift; the lumps are evaluated in cloud space
     * (world minus drift), as {@link DeckField} requires. Returns {@code null} for an absent or non-finite deck.
     */
    public static StyleAEnvelope deck(DeckField d, double driftX, double driftZ, double minX, double minZ, double maxX,
                                      double maxZ, int lod) {
        if (!d.present || !(Double.isFinite(minX) && Double.isFinite(minZ) && Double.isFinite(maxX)
                && Double.isFinite(maxZ) && Double.isFinite(driftX) && Double.isFinite(driftZ))) {
            REFUSED.incrementAndGet();
            return null;
        }
        return new Deck(d, driftX, driftZ, minX, minZ, maxX, maxZ, lod).build();
    }

    static double clamp01(double v) {
        return v < 0 ? 0 : v > 1 ? 1 : v;
    }

    /**
     * The nearest height to {@code y} on the absolute layer grid of level {@code lod} (multiples of its layer height). A
     * cumulus base sits on it, so every cumulus and deck of one level in a tile shares one Y grid and packs into one GPU
     * mesh (CR12: {@code PackedFace} cells are counted from one tile base Y).
     */
    static double gridRound(double y, int lod) {
        double layer = StyleAMesher.layerSize(lod);
        return Math.round(y / layer) * layer;
    }

    /** The highest height at or below {@code y} on the absolute layer grid of level {@code lod}. */
    static double gridFloor(double y, int lod) {
        double layer = StyleAMesher.layerSize(lod);
        return Math.floor(y / layer) * layer;
    }

    // ---- the three kinds -----------------------------------------------------------------------------------------

    /** A dome lobe: column height {@code h · (1 − u²)^p} for {@code u = distance / r} below 1. */
    private record Lobe(double x, double z, double r, double h, double p) {
        double height(double px, double pz) {
            double dx = px - x, dz = pz - z, u2 = (dx * dx + dz * dz) / (r * r);
            if (!(u2 < 1)) {
                return 0;
            }
            return h * Math.pow(1 - u2, p);
        }
    }

    /** Fair cumulus: a gently curved base, a scalloped foot, a main dome and turrets that step inward. */
    static final class Cumulus extends StyleAEnvelope {
        private final Puff[] lobes;

        // Compare squared dome heights. One square root for the winning thermal,
        // no fractional power for each of the overlapping lobes at every column.
        private record Puff(double x, double z, double height2, double slope) {
            static Puff of(double x, double z, double r, double h) {
                return new Puff(x, z, h * h, h * h / (r * r));
            }

            double squared(double px, double pz) {
                double dx = x - px, dz = z - pz;
                return height2 - (dx * dx + dz * dz) * slope;
            }
        }

        private final double cx, cz, radius, depth;
        private final long seed;

        Cumulus(CumulusInstance c, double radius, double depth, int lod, double spread) {
            // Furthest lobe reaches at most hypot(.62, .4) + .60 radii, even at full growth.
            // The base snaps to the level's absolute layer grid (at most half a layer: 2 blocks at level 0), so all
            // cumulus of one level share one Y grid.
            super(KIND_CUMULUS, lod, gridRound(c.baseY(), lod), gridRound(c.baseY(), lod) + depth + 8,
                    c.x() - radius * 1.4, c.z() - radius * 1.4,
                    c.x() + radius * 1.4, c.z() + radius * 1.4, CUMULUS_AMB_SCALE, CUMULUS_OCCLUSION, 0, 14, 1, 150);
            this.seed = c.id();
            SplittableRandom rnd = new SplittableRandom(seed);
            ArrayList<Puff> list = new ArrayList<>(11);
            this.cx = c.x();
            this.cz = c.z();
            this.radius = radius;
            this.depth = depth;
            // Only the lobes vary in width. Keep the grid fixed so growth does
            // not re-index the retained columns or shift their condensation base.
            radius *= spread;
            // A chain of overlapping thermals, all sharing a condensation level.
            // Offset the updraft and its satellites so even the view straight up
            // has scalloped edges rather than a disk around a central dome.
            double axis = rnd.nextDouble() * Math.PI;
            double ux = Math.cos(axis), uz = Math.sin(axis);
            double skew = rnd.nextDouble(-.22, .22);
            double along = rnd.nextDouble(.35, .62);
            // A bent chain can develop a taller flank. Use the same skew throughout
            // its life, and leave narrow, poorly resolved clouds on their central dome.
            // Use the mature radius so the chosen flank stays put as the cloud spreads.
            double bend = AtmosMath.smooth((Math.abs(skew) - .08) / .09)
                    * AtmosMath.smooth((c.radius() / cell - 2) / 2);
            list.add(Puff.of(cx, cz, radius * .60, depth * (1 - .44 * bend)));
            for (int j = -1; j <= 1; j += 2) {
                double d = j * along, cross = skew + rnd.nextDouble(-.18, .18);
                double px = cx + radius * (ux * d - uz * cross);
                double pz = cz + radius * (uz * d + ux * cross);
                double r = rnd.nextDouble(.38, .60);
                double crown = rnd.nextDouble(.32, .86);
                if (j * skew > 0) crown += (1 - crown) * bend;
                else crown *= 1 - .36 * bend;
                // A shallow shoulder joins each satellite to the rising core.
                list.add(Puff.of(.5 * (cx + px), .5 * (cz + pz), radius * .47, depth * .48));
                list.add(Puff.of(px, pz, radius * r, depth * crown));
            }
            int turrets = 3 + rnd.nextInt(4);
            double phase = rnd.nextDouble() * Math.PI * 2;
            for (int t = 0; t < turrets; t++) {
                double a = phase + (t + rnd.nextDouble(-.27, .27)) * Math.PI * 2 / turrets;
                double offset = radius * rnd.nextDouble(.40, .74);
                double r = radius * rnd.nextDouble(.24, .39);
                double h = depth * rnd.nextDouble(.26, .76);
                list.add(Puff.of(cx + Math.cos(a) * offset, cz + Math.sin(a) * offset, r, h));
            }
            this.lobes = list.toArray(new Puff[0]);
        }

        int thickness(double x, double z) {
            double peak = 0;
            for (Puff l : lobes) {
                if (l.height2 > peak) peak = Math.max(peak, l.squared(x, z));
            }
            if (!(peak > 0)) return 0;
            double h = Math.sqrt(peak);
            // Keep the relief fixed under advection. Independent layer-sized jitter
            // can scatter a single shallow thermal into scores of one-cell flakes.
            double width = Math.max(32, .52 * radius);
            double shoulder = valueNoise((x - cx) / width, (z - cz) / width, seed ^ 0xA12L);
            h += .48 * (shoulder - .58) * h * (1 - h / depth) * Math.min(1, h / (2 * layer));
            return (int) Math.round(h / layer);
        }

        @Override
        int[] compute(double x, double z) {
            int n = thickness(x, z);
            if (n <= 0) return EMPTY;
            int bottom = FairRelief.bottom(seed, x - cx, z - cz, radius, layer, n);
            return new int[] {bottom, bottom + n};
        }
    }

    /**
     * Overlapping thermals grow into a stepped tower with five tiers, dome turrets on the four lower
     * ledges, an overshooting dome over the updraft, a flat anvil with an underside that thins toward its rim, and near
     * the player a one-layer shelf cloud on the leading arc. The mature base is flat except under the rain core, where it
     * is lowered in steps. Every column is solid from its floor to its top.
     */
    static final class Storm extends StyleAEnvelope {
        private final StormVolume s;
        private final RainShaft shaft;
        private final long id;
        private final double cx, cz, baseY, rb, reach, dirX, dirZ, moveUnitX, moveUnitZ, flatTop, anvilBase, overshoot,
                coreBase, coreR, shaftX, shaftZ, phase, anvilCentre, anvilSemi;
        private final double[] tierX = new double[StormVolume.TIERS], tierZ = new double[StormVolume.TIERS],
                tierHalf = new double[StormVolume.TIERS], tierTop = new double[StormVolume.TIERS],
                tierPhase = new double[StormVolume.TIERS];
        /** Turret centres and dome heights per ledge (ledges 0 to 3) and turret (up to five). */
        private final double[][] turX = new double[StormVolume.LEDGES][StormVolume.MAX_TURRETS],
                turZ = new double[StormVolume.LEDGES][StormVolume.MAX_TURRETS],
                turDome = new double[StormVolume.LEDGES][StormVolume.MAX_TURRETS];
        private final double[] turBase = new double[StormVolume.LEDGES], turRadius = new double[StormVolume.LEDGES];
        private final int[] turCount = new int[StormVolume.LEDGES];
        private final boolean shelfOn;
        /** Fraction of the pre-anvil silhouette, fading to zero as the tower matures. */
        private final double growing;
        private final Lobe[] risingLobes;

        /** The storm at true scale; {@code shaft} is {@link RainShaft#of} for the same storm and ground. */
        private final SupercellProfile profile;
        private final double young, thermalDepth, feederStretch;

        private static double origin(StormVolume s, RainShaft shaft, int lod, SupercellProfile profile) {
            double dry = s.baseY() - 15; // 14 blocks for the shelf plus one below it
            double bottom = Math.min(shaft.baseCoreY - 1, dry);
            if (profile == null) return bottom;
            // Keep the supercell on its dry grid. Lowering the shaft by a fraction
            // of a layer must not shift the entire underside during a live fade.
            double layer = StyleAMesher.layerSize(lod);
            bottom = Math.min(bottom, s.baseY() - profile.maxDrop());
            return dry - layer * Math.ceil((dry - bottom) / layer);
        }

        Storm(StormVolume s, RainShaft shaft, int lod) {
            this(s, shaft, lod, null, false);
        }

        Storm(StormVolume s, RainShaft shaft, int lod, SupercellProfile profile, boolean commanded) {
            // The origin sits below the core and below the shelf (baseY - 14), so no layer index is negative even when
            // a dry storm has no core rain. The drawn flat base is the layer boundary at or below baseY
            // ({@link #drawnBaseY}); the renderer stretches what is above it by E(d) and keeps what hangs below it.
            super(KIND_STORM, lod, origin(s, shaft, lod, profile), Math.max(s.elY(), s.anvilTopY()) + 8,
                    s.centreX() - stormHalfExtent(s), s.centreZ() - stormHalfExtent(s),
                    s.centreX() + stormHalfExtent(s), s.centreZ() + stormHalfExtent(s),
                    STORM_AMB_SCALE, STORM_OCCLUSION, 0, 30, 0.62, 600);
            this.s = s;
            this.profile = profile;
            this.shaft = shaft;
            this.id = s.id();
            this.cx = s.centreX();
            this.cz = s.centreZ();
            this.baseY = s.baseY();
            this.rb = StormVolume.TOWER_HALF_WIDTH * s.radius();
            this.reach = s.anvilReach();
            this.dirX = s.anvilDirX();
            this.dirZ = s.anvilDirZ();
            double ml = Math.hypot(s.moveX(), s.moveZ());
            this.moveUnitX = ml > 0 ? s.moveX() / ml : 0;
            this.moveUnitZ = ml > 0 ? s.moveZ() / ml : 0;
            this.flatTop = s.anvilFlatTopY();
            this.anvilBase = s.anvilBaseY();
            this.overshoot = s.overshoot();
            // A ridge through the base stops the lowering. The shaft's ground
            // clamp must not push a supercell's floor up through its thin flanks.
            this.coreBase = profile == null ? shaft.baseCoreY : Math.min(baseY, shaft.baseCoreY);
            this.coreR = shaft.radius;
            this.shaftX = shaft.centreX;
            this.shaftZ = shaft.centreZ;
            this.phase = unit(id, SALT_PHASE, 0) * Math.PI * 2;
            // The anvil's own ellipse, as StormVolume.inAnvil defines it, in the same units.
            this.anvilCentre = (StormVolume.ANVIL_DOWNSHEAR - StormVolume.ANVIL_UPWIND) / 2;
            this.anvilSemi = (StormVolume.ANVIL_DOWNSHEAR + StormVolume.ANVIL_UPWIND) / 2;
            for (int k = 0; k < StormVolume.TIERS; k++) {
                tierX[k] = s.tierCentreX(k);
                tierZ[k] = s.tierCentreZ(k);
                tierHalf[k] = s.tierHalfWidth(k);
                tierTop[k] = s.tierTopY(k);
                tierPhase[k] = unit(id, SALT_TIER, k) * Math.PI * 2;
            }
            for (int l = 0; l < StormVolume.LEDGES; l++) {
                turCount[l] = s.turretCount(l);
                turRadius[l] = s.turretRadius(l);
                turBase[l] = s.turretY(l);
                double span = Math.max(0, tierTop[l + 1] - turBase[l]);
                for (int j = 0; j < turCount[l]; j++) {
                    turX[l][j] = s.turretX(l, j);
                    turZ[l][j] = s.turretZ(l, j);
                    turDome[l][j] = span * (0.45 + 0.45 * unit(id, SALT_TURRET, l * StormVolume.MAX_TURRETS + j));
                }
            }
            this.shelfOn = !commanded && profile == null && layer <= 8;
            // Before the rising tower reaches its anvil, use overlapping thermals. Blend
            // back into the existing tiers as the crown reaches the anvil underside.
            double headroom = anvilBase - baseY;
            double gap = headroom > 0 ? (anvilBase - s.towerTopY()) / headroom : 0;
            // A commanded storm starts at 15% age even in stable air. Reserving the whole
            // anvil thickness before it spreads can leave just the shaft disk and a loose shelf.
            this.young = commanded && rb > 0 ? 1 - AtmosMath.smooth(reach / s.radius()) : 0;
            this.growing = young > 0 ? young : s.stage() == CloudGeometry.STAGE_TOWERING && reach == 0 && rb > 0
                    ? AtmosMath.smooth(gap / .24) : 0;
            // Some of the head doubles as the top of the rising thermals when
            // there is little free column below it. Never raise the sampled top.
            this.thermalDepth = profile != null && reach > 0 && s.towerTopY() >= anvilBase
                    ? Math.max(s.towerHeight(), Math.min(20, .75 * (s.topY() - baseY))) : s.towerHeight();
            this.feederStretch = profile == null ? 1 : profile.feederStretch(ml, s.towerHeight());
            this.risingLobes = growing > 0 || profile != null ? buildRisingLobes(young) : null;
        }

        private Lobe[] buildRisingLobes(double young) {
            // Fixed in cell space, including the short, trailing bank over the shaft.
            // The real updraft determines height. No turret rises past the sampled top.
            double depth = thermalDepth + young * (s.topY() - s.towerTopY());
            // Keep the incipient cloud compact when the lid leaves only a few drawable layers.
            double width = young == 0 ? 1 : 1 - young * (1 - Math.min(1, 2.5 * depth / rb));
            double scale = rb * width;
            var rnd = new SplittableRandom(id ^ SALT_TURRET);
            var lobes = new Lobe[10];
            lobes[0] = new Lobe(width == 1 ? tierX[3] : cx + (tierX[3] - cx) * width, width == 1 ? tierZ[3] : cz + (tierZ[3] - cz) * width, .65 * scale, depth, .57);
            lobes[1] = new Lobe(cx, cz, 1.08 * scale, depth * .44, .6);
            // Spread the feeder across more of the shaft while the lid is
            // low. Keep the trailing flank over the developing wall.
            double flank = .81 + .005 * (thermalDepth - s.towerHeight());
            lobes[2] = new Lobe(width == 1 ? shaftX : cx + (shaftX - cx) * width, width == 1 ? shaftZ : cz + (shaftZ - cz) * width, flank * coreR * width, depth * .32, .57);
            for (int i = 3; i < lobes.length; i++) {
                double angle = phase + (i + rnd.nextDouble(-.23, .23)) * Math.PI * 2 / (lobes.length - 3);
                double offset = scale * rnd.nextDouble(.53, .95);
                double r = scale * rnd.nextDouble(.38, .65);
                double h = depth * rnd.nextDouble(.45, .93);
                lobes[i] = new Lobe(cx + offset * Math.cos(angle), cz + offset * Math.sin(angle), r, h, .56);
            }
            return lobes;
        }

        /**
         * The layer boundary at or below the storm's base, before the shallow rise toward a young cloud's rim.
         * Everything drawn above it is the tower and anvil. The wet foot hangs below.
         */
        public double drawnBaseY() {
            return y0 + Math.floor((baseY - y0) / layer) * layer;
        }

        /** The storm this envelope draws. */
        public StormVolume volume() {
            return s;
        }

        /** Horizontal half-extent of the storm's bounding box: its reach or radius, with margin for the anvil and the lean. */
        private static double stormHalfExtent(StormVolume s) {
            return Math.max(s.radius(), s.anvilReach()) * 1.3 + 64;
        }

        /** The anvil's normalised ellipse value at (x, z): at most 1 inside {@link StormVolume#inAnvil}; +inf with no anvil. */
        double anvilEllipse(double x, double z) {
            if (!(reach > 0)) {
                return Double.POSITIVE_INFINITY;
            }
            AtmosMath.Vec2 p = CellShape.alongAcross(x - cx, z - cz, dirX, dirZ);
            double u = (p.x() - anvilCentre * reach) / (anvilSemi * reach);
            double v = p.z() / (StormVolume.ANVIL_HALF_ACROSS * reach);
            return u * u + v * v;
        }

        private double tierHeight(double x, double z, double rho, boolean inCore) {
            // Tower: the highest tier whose squircle rim (exponent 4, wobbling with a three- and five-lobed shape) holds
            // the column, then the dome turrets on the ledges and the overshooting dome over the updraft. h is above baseY.
            double h = 0;
            for (int k = StormVolume.TIERS - 1; k >= 0; k--) {
                double tx = x - tierX[k], tz = z - tierZ[k], th = Math.atan2(tz, tx);
                double lobe = 1 + 0.05 * Math.sin(3 * th + tierPhase[k]) + 0.03 * Math.sin(5 * th - tierPhase[k]);
                double rr = tierHalf[k] * lobe;
                if (Math.pow(Math.abs(tx) / rr, 4) + Math.pow(Math.abs(tz) / rr, 4) < 1) {
                    h = tierTop[k] - baseY;
                    break;
                }
            }
            for (int l = 0; l < StormVolume.LEDGES; l++) {
                double tr = turRadius[l];
                if (!(tr > 0)) {
                    continue;
                }
                for (int j = 0; j < turCount[l]; j++) {
                    double ddx = x - turX[l][j], ddz = z - turZ[l][j], d2 = ddx * ddx + ddz * ddz;
                    if (d2 < tr * tr) {
                        h = Math.max(h, turBase[l] + turDome[l][j] * Math.sqrt(1 - d2 / (tr * tr)) - baseY);
                    }
                }
            }
            if (overshoot > 0 && rho < rb * 0.34) {
                double u2 = rho * rho / (rb * 0.34 * rb * 0.34);
                h = Math.max(h, flatTop + (overshoot + 2) * Math.sqrt(1 - u2) - baseY);
            }
            // Foot over the rain core: low and broad, the rest of the dark flat base.
            if (inCore) {
                h = Math.max(h, (flatTop - baseY) * 0.12 * (0.8 + 0.4 * valueNoise(x / 90, z / 90, 17)));
            }
            return h;
        }

        @Override
        int[] compute(double x, double z) {
            double dx = x - cx, dz = z - cz, rho = Math.hypot(dx, dz), theta = Math.atan2(dz, dx);
            // With no anvil, the widest feature is the rain foot, offset from the centre.
            if (growing == 1 && rho > .6 * s.radius()) return EMPTY;
            double cdx = x - shaftX, cdz = z - shaftZ, coreRho = Math.hypot(cdx, cdz);
            double coreLobe = 1 + 0.1 * Math.sin(3 * theta + phase);
            boolean inCore = coreRho < coreR * coreLobe;
            // Lower the floor in steps under the rain core.
            double floor = baseY;
            if (inCore) {
                floor = baseY - (baseY - coreBase) * clamp01((coreR * coreLobe - coreRho) / (coreR * 0.45));
            }
            // The inner supercell uses its thermal crown instead of the generic tiers.
            boolean feeder = profile != null && rho < .6 * s.radius();
            double h = growing < 1 && !feeder ? tierHeight(x, z, rho, inCore) : 0;
            if (growing > 0) {
                // No solid disk just because the nominal shaft has a radius. Ease in
                // the foot as rain develops, retaining the physical core lowering.
                double crown = 0;
                for (Lobe lobe : risingLobes) crown = Math.max(crown, lobe.height(x, z));
                double rim = clamp01(rho / (1.55 * rb));
                double rise = Math.min(16, .16 * s.towerHeight()) * rim * rim * (2 - rim * rim);
                if (young > 0) {
                    double depth = s.topY() - baseY;
                    double edge = 1 - clamp01(crown / Math.max(1, depth));
                    rise += young * (Math.min(14, depth * .45) * edge * edge - rise);
                    rise = Math.min(rise, crown * .64);
                }
                if (inCore) {
                    double wet = shaft.intensity * clamp01((coreR * coreLobe - coreRho) / (.4 * coreR));
                    crown = Math.max(crown, .26 * s.towerHeight() * wet);
                    rise *= 1 - wet;
                }
                floor += growing * rise;
                h += growing * (crown - h);
            }
            if (profile != null) {
                if (feeder) {
                    double crown = 0;
                    for (int i = 0; i < risingLobes.length; i++) {
                        Lobe lobe = risingLobes[i];
                        if (i == 2 && feederStretch > 1) {
                            // Spread the existing trailing bank across the shaft.
                            // Reciprocal axes preserve its area, peak and volume.
                            double lx = x - lobe.x, lz = z - lobe.z;
                            double along = (lx * moveUnitX + lz * moveUnitZ) * feederStretch;
                            double across = (lz * moveUnitX - lx * moveUnitZ) / feederStretch;
                            crown = Math.max(crown, lobe.height(lobe.x + along, lobe.z + across));
                        } else {
                            crown = Math.max(crown, lobe.height(x, z));
                        }
                    }
                    // Keep an uninterrupted feeder underneath the downshear cap, including the overshoot.
                    double axis = Math.hypot(x - tierX[StormVolume.TIERS - 1], z - tierZ[StormVolume.TIERS - 1]) / (.52 * rb);
                    if (axis < 1) {
                        double lift = Math.min(1, 2 * (1 - axis * axis));
                        double peak = s.towerTopY() < anvilBase ? s.towerTopY() : s.elY();
                        crown = Math.max(crown, (peak - baseY - overshoot * axis * axis) * lift);
                    }
                    h = crown;
                }
                double drop = profile.drop(dx, dz);
                if (drop > 0) {
                    floor = Math.min(floor, baseY - drop);
                    h = Math.max(h, Math.min(s.towerHeight(), .55 * drop + layer));
                }
            }
            int[] out = new int[6];
            int n = 0;
            if (h > 0) {
                int lo = (int) Math.floor((floor - y0) / layer), hi = (int) Math.round((baseY + h - y0) / layer);
                // Dry air curls the thin flanks up between thermals. Work in the moving
                // storm frame, leaving the central feeder and all lowered voxels intact.
                if (profile != null && layer <= 16 && hi > lo && floor >= drawnBaseY() && rho > .55 * rb) {
                    double exposure = clamp01((rho / rb - .55) / .65);
                    double depth = thermalDepth;
                    double edge = 1 - clamp01(h / depth);
                    double lift = Math.min(14, .36 * depth) * exposure * edge - 2 * (baseY - floor);
                    // Fold the thin ends up with the base, thickening the join first.
                    if (lift >= .18 * layer && depth >= 1.5 * layer) {
                        hi = Math.max(hi, lo + 2);
                        if (lift >= .5 * layer) lo++;
                    }
                }
                if (hi > lo) {
                    out[n++] = lo;
                    out[n++] = hi;
                }
            }
            if (profile != null) {
                double depth = profile.canopy(dx, dz);
                if (depth > 0) {
                    // A shallow anvil cannot roll below its own feeder into
                    // the rain-foot pass before there is any lowering.
                    double roll = Math.min(profile.roll(depth), Math.max(0, flatTop - baseY - depth));
                    int lo = (int) Math.floor((flatTop - depth - roll - y0) / layer);
                    double cap = flatTop - roll;
                    // Only lift existing columns. Keep the thin rim and the underside intact.
                    if (Math.round((cap - y0) / layer) > lo) {
                        int hi = (int) Math.round((cap + profile.plume(dx, dz, depth) - y0) / layer);
                        n = union(out, n, lo, hi);
                    }
                }
                return n == 0 ? EMPTY : Arrays.copyOf(out, n);
            }
            // Anvil: a flat underside that thins toward the rim, inside StormVolume's ellipse (with a six per cent wobble).
            double e = anvilEllipse(x, z);
            if (e < 1.06) {
                e *= 1 + 0.06 * Math.sin(5 * theta + phase);
            }
            if (e < 1) {
                double thin = 0.78 * e * e;
                // A mature updraft feeds the underside of the anvil. Keep the crown joined to it,
                // then ease back to the thin rim outside the tower. A decaying trunk can still separate.
                if (s.towerTopY() >= anvilBase && rb > 0 && rho < 2 * rb) {
                    double edge = clamp01((rho - rb) / rb);
                    thin *= edge * edge * (3 - 2 * edge);
                }
                int alo = (int) Math.floor((anvilBase + (flatTop - anvilBase) * thin - y0) / layer);
                int ahi = (int) Math.round((flatTop - y0) / layer);
                if (ahi > alo) {
                    n = union(out, n, alo, ahi);
                }
            }
            // Shelf cloud on the leading arc, only where a layer is 8 blocks or less.
            if (shelfOn && rho > 0) {
                double cosA = (dx * moveUnitX + dz * moveUnitZ) / rho;
                if (cosA > .5 + growing && rho > rb * 1.2 && rho < rb * 1.55) {
                    int slo = (int) Math.floor((baseY - 14 - y0) / layer), shi = (int) Math.round((baseY - 6 - y0) / layer);
                    if (shi > slo) {
                        n = union(out, n, slo, shi);
                    }
                }
            }
            return n == 0 ? EMPTY : Arrays.copyOf(out, n);
        }
    }

    /** A tile of one deck: flat top, lumps hanging under a flat base, and scud below the base in the near levels. */
    static final class Deck extends StyleAEnvelope {
        private final DeckField d;
        private final double driftX, driftZ;

        Deck(DeckField d, double driftX, double driftZ, double minX, double minZ, double maxX, double maxZ, int lod) {
            // The origin is on the level's absolute layer grid, so a deck shares the Y grid of the tile's cumulus.
            super(KIND_DECK, lod, gridFloor(d.baseY - 24, lod), d.topY + 1, minX, minZ, maxX, maxZ, DECK_AMB_SCALE, DECK_OCCLUSION,
                    d.topY - (d.baseY + DeckField.MAX_DEPTH),
                    20, 1, 150);
            this.d = d;
            this.driftX = driftX;
            this.driftZ = driftZ;
        }

        @Override
        int[] compute(double x, double z) {
            double under = d.undersideY(x - driftX, z - driftZ);
            int lo = (int) Math.floor((under - y0) / layer + 1e-9);
            int hi = (int) Math.round((d.topY - y0) / layer);
            if (layer <= 8 && d.scud) {
                double scud = valueNoise(x / 31, z / 31, SALT_SCUD);
                if (scud > 0.76 && hash01(x, z, SALT_SCUD ^ 99) > 0.3) {
                    int slo = (int) Math.floor((d.baseY - 14 - y0) / layer);
                    int shi = slo + 1 + (scud > 0.86 ? 1 : 0);
                    if (shi < lo && shi > slo) {
                        return hi > lo ? new int[] {slo, shi, lo, hi} : new int[] {slo, shi};
                    }
                }
            }
            return hi > lo ? new int[] {lo, hi} : EMPTY;
        }
    }

    // ---- hashing and noise ---------------------------------------------------------------------------------------

    /** A hash of a horizontal position and a seed, in [0, 1). Equal inputs give equal outputs. */
    static double hash01(double x, double z, long seed) {
        long h = seed ^ Double.doubleToLongBits(Math.floor(x)) * 0x9E3779B97F4A7C15L
                ^ Double.doubleToLongBits(Math.floor(z)) * 0xC2B2AE3D27D4EB4FL;
        return mix(h);
    }

    /** A hash of an object id and two small keys, in [0, 1). */
    static double unit(long id, long salt, long k) {
        long h = id ^ salt * 0x9E3779B97F4A7C15L ^ k * 0xC2B2AE3D27D4EB4FL;
        return mix(h);
    }

    private static double mix(long h0) {
        long h = h0;
        h ^= h >>> 30;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 27;
        h *= 0x94D049BB133111EBL;
        h ^= h >>> 31;
        return (h >>> 11) * 0x1.0p-53;
    }

    private static double ihash(long x, long z, long seed) {
        return mix(seed ^ x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL);
    }

    /** Smooth value noise in [0, 1] with unit wavelength, used for the storm foot and the deck scud. */
    static double valueNoise(double x, double z, long seed) {
        long xi = (long) Math.floor(x), zi = (long) Math.floor(z);
        double fx = x - xi, fz = z - zi;
        fx = fx * fx * (3 - 2 * fx);
        fz = fz * fz * (3 - 2 * fz);
        double a = ihash(xi, zi, seed), b = ihash(xi + 1, zi, seed), c = ihash(xi, zi + 1, seed), d = ihash(xi + 1, zi + 1, seed);
        return (a + (b - a) * fx) + ((c + (d - c) * fx) - (a + (b - a) * fx)) * fz;
    }
}
