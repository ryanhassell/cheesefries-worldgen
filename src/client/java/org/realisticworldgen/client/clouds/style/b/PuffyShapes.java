package org.realisticworldgen.client.clouds.style.b;

import org.realisticworldgen.client.clouds.CloudBase;
import org.realisticworldgen.client.clouds.CumulusInstance;
import org.realisticworldgen.client.clouds.DeckField;
import org.realisticworldgen.client.clouds.StormVolume;
import org.realisticworldgen.client.clouds.style.a.SupercellProfile;
import org.realisticworldgen.planet.Noise;
import org.realisticworldgen.planet.atmosphere.AtmosMath;
import org.realisticworldgen.planet.atmosphere.CellShape;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.ToDoubleFunction;

/**
 * Style B "Puffy voxel" shapes (CLOUD-RENDERER.md 2.3, task CR13): signed distance functions in blocks, positive inside a
 * cloud, that {@link PuffyVoxeliser} samples at each voxel centre. Ported from the style-B candidate's {@code PuffyCloudShapes}
 * (branch {@code clouds/style-b}), with every input taken from the shared envelopes of CLOUD-RENDERER.md 1.3:
 *
 * <ul>
 *   <li>{@link Cumulus} from a {@link CumulusInstance}: its centre, footprint, depth and growth (the depth follows
 *       {@code 0.35 + 0.65 g}, and the surface erodes by {@code 6 (1 - g)} blocks, as style B drew it).</li>
 *   <li>{@link Deck} from a {@link DeckField}: its flat base and top. The underside keeps style B's blocky pillows.</li>
 *   <li>{@link Scud} from a {@link DeckField} whose scud flag is set, stretched along the steering wind.</li>
 *   <li>{@link Storm} from a {@link StormVolume}: the stepped tower, flank turrets, anvil and dome all lie inside the
 *       volume's own envelope, so the voxels never leave the shape the shadow mask and the light march use.</li>
 * </ul>
 *
 * <p>Coordinates are in whatever frame the caller passes. The production scene passes cloud space (world minus the layer's
 * drift), so the voxels drift as one rigid frame (1.4). Nothing here reads the level or the clock.
 *
 * <p>A {@code Scaled} apparent-height rule from the candidate is not ported: the far-storm display factor is the shared
 * {@link org.realisticworldgen.client.clouds.FarStormScale} (1.5), applied by the renderer, not by the shapes.
 *
 * <p>Pure: imports only {@code java.*} and the planet's own packages. A non-finite or out-of-range input is replaced or
 * clamped and counted in {@link #clampedInputs()}; nothing here throws on a numeric range.
 */
public final class PuffyShapes {
    private PuffyShapes() {}

    /** Shape kind for cumulus. Drives the lighting constants in the light march (CR14). */
    public static final int CUMULUS = 0;
    /** Shape kind for decks and scud. Scud shares the deck lighting, as in the candidate. */
    public static final int DECK = 1;
    /** Shape kind for convective storms. */
    public static final int STORM = 2;

    /** Rim chance for each kind (CLOUD-RENDERER 6, CR13): cumulus 55%, storm 45%, deck 25%, scud 60%. */
    public static final double FRINGE_CUMULUS = 0.55;
    public static final double FRINGE_STORM = 0.45;
    public static final double FRINGE_DECK = 0.25;
    public static final double FRINGE_SCUD = 0.60;

    /** Largest finite horizontal coordinate in blocks accepted; bigger values are clamped and counted. */
    static final double COORDINATE_MAX = 1e7;

    private static final AtomicLong CLAMPED = new AtomicLong();

    /** Number of inputs that were replaced or clamped since the process started. */
    public static long clampedInputs() {
        return CLAMPED.get();
    }

    /** One cloud object: a bounding box, a flat base, an optical density for lighting and an SDF. */
    public abstract static class Shape {
        public double minX, maxX, minY, maxY, minZ, maxZ;
        public int kind;
        /** Extinction per block for the baked self-shadowing (sun and sky occlusion). */
        public double sigma;
        /** Flat base Y: voxels whose bottom is within one voxel of it never turn translucent. */
        public double baseY;
        /** Grey albedo of the cloud: white cumulus 1.0, storm towers a little greyer. */
        public double albedo = 1.0;
        /** Probability that an outermost voxel above the base is drawn translucent (soft rim). */
        public double fringeChance = FRINGE_CUMULUS;
        /** Smallest horizontal size in blocks; a tile whose voxels are more than 40% of it skips the shape. */
        public double feature = Double.POSITIVE_INFINITY;
        /** Growth state 0..1; 1 is a fully grown cloud. */
        public double life = 1.0;

        /** Signed distance in blocks, positive inside the cloud. */
        public abstract double sdf(double x, double y, double z);

        /** Restricts the primitives to those that can reach the given column window (one mesher tile). */
        public void window(double x0, double x1, double z0, double z1) {}

        /** Removes any window, so the shape is evaluated over all its primitives again. */
        public void clearWindow() {}
    }

    // ---- primitives ---------------------------------------------------------------------------------------------

    record Ball(double x, double y, double z, double r) {}

    /** Vertical capsule from y0 to y1 (centres of the caps) with radius r. */
    record Pillar(double x, double z, double y0, double y1, double r) {}

    static double ball(Ball b, double x, double y, double z) {
        double dx = x - b.x, dy = y - b.y, dz = z - b.z;
        return b.r - Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    static double pillar(Pillar p, double x, double y, double z) {
        double cy = Math.max(p.y0, Math.min(p.y1, y));
        double dx = x - p.x, dy = y - cy, dz = z - p.z;
        return p.r - Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    static double smoothstep(double t) {
        double c = Math.max(0, Math.min(1, t));
        return c * c * (3 - 2 * c);
    }

    /** Deterministic random stream (SplitMix64 counter, through the planet's hash). */
    static final class Rng {
        long s;

        Rng(long seed) {
            s = seed;
        }

        double next() {
            s += 0x9E3779B97F4A7C15L;
            return Noise.unit(s);
        }

        double range(double lo, double hi) {
            return lo + (hi - lo) * next();
        }
    }

    /** The primitives of a list that can reach a window, padded by {@code pad} blocks. */
    static <T> List<T> near(List<T> all, ToDoubleFunction<T> px, ToDoubleFunction<T> pz, ToDoubleFunction<T> pr,
                            double x0, double x1, double z0, double z1, double pad) {
        List<T> out = new ArrayList<>();
        for (T t : all) {
            double x = px.applyAsDouble(t), z = pz.applyAsDouble(t), r = pr.applyAsDouble(t) + pad;
            if (x + r >= x0 && x - r <= x1 && z + r >= z0 && z - r <= z1) {
                out.add(t);
            }
        }
        return out;
    }

    /** Finite and within {@link #COORDINATE_MAX}, or replaced by {@code neutral} and counted. */
    static double coord(double v, double neutral) {
        if (Double.isNaN(v) || Math.abs(v) > COORDINATE_MAX) {
            CLAMPED.incrementAndGet();
            return neutral;
        }
        return v;
    }

    /** A positive value, or {@code floor} (counted) for a NaN, zero or negative input. */
    static double positive(double v, double floor) {
        if (!(v >= floor)) {
            CLAMPED.incrementAndGet();
            return floor;
        }
        return v;
    }

    // ---- factories ----------------------------------------------------------------------------------------------

    /** The cumulus shape of one placed cloud. */
    public static Cumulus cumulus(CumulusInstance c) {
        return new Cumulus(c);
    }

    /**
     * The deck shape over the box {@code [x0, x1] × [z0, z1]}, or {@code null} when the deck is absent (no cover, or a
     * fog layer). Its base and top are the deck's.
     */
    public static Deck deck(DeckField d, double x0, double x1, double z0, double z1) {
        if (!d.present) {
            return null;
        }
        return new Deck(d, x0, x1, z0, z1);
    }

    /**
     * The scud shape under the deck over the box, or {@code null} unless the deck is present and rains hard enough to drop
     * scud. {@code windX} and {@code windZ} are the steering wind (any length; a zero wind is east).
     */
    public static Scud scud(DeckField d, double windX, double windZ, double x0, double x1, double z0, double z1) {
        if (!d.present || !d.scud) {
            return null;
        }
        return new Scud(d, windX, windZ, x0, x1, z0, z1);
    }

    /** The storm shape of one volume, at true scale. */
    public static Storm storm(StormVolume s) {
        return new Storm(s);
    }

    // ---- cumulus ------------------------------------------------------------------------------------------------

    /**
     * A fair-weather cumulus: a wide flattened skirt on the flat base, 3 to 6 rounded turrets (vertical capsules) of
     * different heights, the tallest near the middle, and cauliflower billows on the turret caps and upper sides.
     */
    public static final class Cumulus extends Shape {
        final List<Ball> balls = new ArrayList<>();
        final List<Pillar> pillars = new ArrayList<>();
        final double cx, cz, radius, depth;
        final double skirtR, skirtH;
        final long seed;
        private List<Ball> aBalls;
        private List<Pillar> aPillars;

        Cumulus(CumulusInstance c) {
            this.kind = CUMULUS;
            this.sigma = 0.055;
            this.fringeChance = FRINGE_CUMULUS;
            this.life = Math.max(0, Math.min(1, positive(c.growth(), 0)));
            this.seed = c.id() * 0x2545F4914F6CDD1DL + 17;
            this.cx = coord(c.x(), 0);
            this.cz = coord(c.z(), 0);
            this.baseY = coord(c.baseY(), 0);
            this.radius = positive(c.radius(), 1);
            double fullDepth = positive(c.depth(), 1);
            this.depth = fullDepth * (0.35 + 0.65 * life);
            this.feature = 2 * radius;
            Rng rng = new Rng(seed);
            double r = radius;
            double d = depth;
            skirtR = r * 0.8;
            skirtH = Math.min(d * 0.3, 8 + 0.08 * r);
            int turrets = 3 + (int) Math.min(3, r / 16);
            double maxTop = baseY + d;
            for (int t = 0; t < turrets; t++) {
                double ang = rng.range(0, Math.PI * 2);
                double off = t == 0 ? r * rng.range(0, 0.12) : r * rng.range(0.28, 0.62);
                double tx = cx + StrictMath.cos(ang) * off;
                double tz = cz + StrictMath.sin(ang) * off;
                // Turret radius: wide clouds have wide turrets; shallow clouds stay lenses.
                double tr = (t == 0 ? 0.5 : rng.range(0.30, 0.44)) * r;
                tr = Math.min(tr, Math.max(7, d * (t == 0 ? 0.62 : 0.5)));
                double top = t == 0 ? maxTop : baseY + d * rng.range(0.5, 0.85) * (1 - 0.35 * off / r);
                double y1 = Math.max(baseY + tr * 0.35, top - tr);
                pillars.add(new Pillar(tx, tz, baseY - tr, y1, tr));
                // Billows on the cap: smaller balls on the upper hemisphere of the turret.
                int billows = 4 + (int) rng.range(0, 4);
                for (int k = 0; k < billows; k++) {
                    double a = rng.range(0, Math.PI * 2);
                    double el = rng.range(0.25, 1.25);
                    double br = tr * rng.range(0.34, 0.56);
                    double dist = tr * rng.range(0.62, 0.86);
                    double bx = tx + StrictMath.cos(a) * StrictMath.cos(el) * dist;
                    double bz = tz + StrictMath.sin(a) * StrictMath.cos(el) * dist;
                    double by = y1 + StrictMath.sin(el) * dist;
                    balls.add(new Ball(bx, Math.min(by, maxTop - br * 0.6), bz, br));
                }
                // Side lumps down the turret flanks.
                int side = 2 + (int) rng.range(0, 3);
                for (int k = 0; k < side; k++) {
                    double a = rng.range(0, Math.PI * 2);
                    double hy = baseY + (y1 - baseY) * rng.range(0.2, 0.9);
                    double br = tr * rng.range(0.3, 0.45);
                    double dist = tr * rng.range(0.75, 0.95);
                    balls.add(new Ball(tx + StrictMath.cos(a) * dist, hy, tz + StrictMath.sin(a) * dist, br));
                }
            }
            double reach = r * 1.25 + 4;
            minX = cx - reach;
            maxX = cx + reach;
            minZ = cz - reach;
            maxZ = cz + reach;
            minY = baseY;
            maxY = maxTop + 4;
        }

        @Override
        public void window(double x0, double x1, double z0, double z1) {
            aBalls = near(balls, Ball::x, Ball::z, Ball::r, x0, x1, z0, z1, 6);
            aPillars = near(pillars, Pillar::x, Pillar::z, Pillar::r, x0, x1, z0, z1, 6);
        }

        @Override
        public void clearWindow() {
            aBalls = null;
            aPillars = null;
        }

        @Override
        public double sdf(double x, double y, double z) {
            if (y < baseY) {
                return y - baseY;
            }
            List<Ball> bs = aBalls != null ? aBalls : balls;
            List<Pillar> ps = aPillars != null ? aPillars : pillars;
            // Use the same shallow bowl for the lower clipping surface as the block mesh.
            double above = y - baseY - CloudBase.rise(x - cx, z - cz, radius);
            if (above < 0) return above;
            double ex = (x - cx) / skirtR, ey = (y - baseY) / skirtH, ez = (z - cz) / skirtR;
            double s = (1 - Math.sqrt(ex * ex + ey * ey + ez * ez)) * Math.min(skirtR, skirtH);
            for (Pillar p : ps) {
                s = Math.max(s, pillar(p, x, y, z));
            }
            for (Ball b : bs) {
                s = Math.max(s, ball(b, x, y, z));
            }
            // Fine lumpiness at voxel scale (4-block noise, plus 13-block erosion so edges are ragged).
            double n = 0.8 * Noise.value(seed, x / 4.3, y / 4.3, z / 4.3)
                    + 2.2 * Noise.value(seed + 7, x / 13.0, y / 9.0, z / 13.0);
            // Fading life erodes the cloud from the edges (dissipation) and grows it in (growth).
            return Math.min(above, s + n - (1 - life) * 6);
        }
    }

    // ---- deck ---------------------------------------------------------------------------------------------------

    /**
     * A closed deck between the {@link DeckField}'s base and top. Its underside is blocky pillows: one per jittered 90-block
     * cell, 34 to 60 blocks in radius, with steep edges. Each pillow hangs 5 to 14 blocks below the level
     * {@code deckBase + 14}, and a slow wobble of ±4 blocks is added, so the underside lies between 4 blocks below and 18
     * blocks above the field's base. The top dips by up to 90 blocks. Scale the relief to the available depth so
     * the two surfaces cannot cross on shallow sheets. Cloud-map coverage determines where the holes belong.
     *
     * <p>Deviation from the shared envelope: the candidate's pillow underside is kept as drawn, so this shape does not read
     * {@link DeckField#undersideY} or {@link DeckField#lumpDepth}. Consumers that assume the deck's lowest point is the field
     * base may see solid up to about 4 blocks below it. The deck test pins the bound {@code base - 6}.
     */
    public static final class Deck extends Shape {
        final double topY;
        final double deckBase;
        final long seed = 0xDECCL;

        Deck(DeckField d, double x0, double x1, double z0, double z1) {
            this.kind = DECK;
            this.sigma = 0.012;
            this.fringeChance = FRINGE_DECK;
            this.albedo = 0.95;
            this.deckBase = coord(d.baseY, 0);
            this.topY = Math.max(deckBase, coord(d.topY, deckBase));
            this.baseY = deckBase - 2;
            minX = coord(x0, -1e4);
            maxX = coord(x1, 1e4);
            minZ = coord(z0, -1e4);
            maxZ = coord(z1, 1e4);
            minY = deckBase - 6;
            maxY = topY + 8;
        }

        /** Underside of the pillows at (x, z), absolute Y. */
        double baseAt(double x, double z) {
            double cell = 90;
            int ci = (int) Math.floor(x / cell), cj = (int) Math.floor(z / cell);
            double hang = 0;
            for (int dj = -1; dj <= 1; dj++) {
                for (int di = -1; di <= 1; di++) {
                    int i = ci + di, j = cj + dj;
                    long h = Noise.mix(seed ^ (i * 0x9E3779B97F4A7C15L) ^ (j * 0xC2B2AE3D27D4EB4FL));
                    double px = (i + 0.15 + 0.7 * Noise.unit(h)) * cell;
                    double pz = (j + 0.15 + 0.7 * Noise.unit(h + 1)) * cell;
                    double rx = 34 + 26 * Noise.unit(h + 2), rz = rx * (0.7 + 0.5 * Noise.unit(h + 4));
                    double d = StrictMath.hypot((x - px) / rx, (z - pz) / rz);
                    if (d < 1) {
                        double edge = Math.min(1, (1 - d) / 0.35);
                        hang = Math.max(hang, (5 + 9 * Noise.unit(h + 3)) * edge * edge * (3 - 2 * edge));
                    }
                }
            }
            double broad = 4 * Noise.value(seed + 1, x / 300.0, 0.3, z / 300.0);
            return deckBase + (14 - hang + broad) * Math.min(1, (topY - deckBase) / 40);
        }

        @Override
        public double sdf(double x, double y, double z) {
            double b = baseAt(x, z);
            return distance(x, y, z, b, topAt(x, z, b));
        }

        double topAt(double x, double z, double b) {
            // Preserve a 16-block voxel and room for the fine noise on both sides when the slab permits.
            double relief = Math.clamp((topY - b - 18) / 90, 0, 1);
            return topY - relief * (45 + 32 * Noise.value(seed + 2, x / 420.0, 0.7, z / 420.0)
                    + 13 * Noise.value(seed + 6, x / 160.0, 0.2, z / 160.0));
        }

        double distance(double x, double y, double z, double b, double t) {
            return Math.min(y - b, t - y) + 0.7 * Noise.value(seed + 7, x / 5.0, y / 5.0, z / 5.0);
        }
    }

    /**
     * Ragged scud (stratus fractus) under a raining deck: sparse dark fragments 10 to 35 blocks long, 6 to 14 across and
     * 2 to 4.5 thick, stretched along the steering wind, 7 to 17 blocks under the deck base.
     */
    public static final class Scud extends Shape {
        static final double CELL = 80;
        final long seed = 0x5C0DL;
        final double deckBase;
        final double windX, windZ;

        Scud(DeckField d, double windX, double windZ, double x0, double x1, double z0, double z1) {
            this.kind = DECK;
            this.sigma = 0.03;
            this.albedo = 0.86;
            this.fringeChance = FRINGE_SCUD;
            this.deckBase = coord(d.baseY, 0);
            double wx = coord(windX, 1), wz = coord(windZ, 0);
            double l = StrictMath.hypot(wx, wz);
            if (!(l > 1e-12)) {
                wx = 1;
                wz = 0;
                l = 1;
            }
            this.windX = wx / l;
            this.windZ = wz / l;
            this.baseY = deckBase - 40;
            minX = coord(x0, -1e4);
            maxX = coord(x1, 1e4);
            minZ = coord(z0, -1e4);
            maxZ = coord(z1, 1e4);
            minY = deckBase - 24;
            maxY = deckBase - 2;
        }

        @Override
        public double sdf(double x, double y, double z) {
            int ci = (int) Math.floor(x / CELL), cj = (int) Math.floor(z / CELL);
            double s = -1e9;
            for (int dj = -1; dj <= 1; dj++) {
                for (int di = -1; di <= 1; di++) {
                    int i = ci + di, j = cj + dj;
                    long h = Noise.mix(seed ^ (i * 0x9E3779B97F4A7C15L) ^ (j * 0xC2B2AE3D27D4EB4FL));
                    if (Noise.unit(h + 9) > 0.30) {
                        continue;
                    }
                    double px = (i + 0.5) * CELL + 30 * (Noise.unit(h) - 0.5);
                    double pz = (j + 0.5) * CELL + 30 * (Noise.unit(h + 1) - 0.5);
                    double py = deckBase - 7 - 10 * Noise.unit(h + 2);
                    double along = 10 + 25 * Noise.unit(h + 3);
                    double across = 6 + 8 * Noise.unit(h + 4);
                    double thick = 2 + 2.5 * Noise.unit(h + 5);
                    double dx = x - px, dz = z - pz;
                    double ua = (dx * windX + dz * windZ) / along;
                    double uc = (-dx * windZ + dz * windX) / across;
                    double uy = (y - py) / thick;
                    s = Math.max(s, (1 - Math.sqrt(ua * ua + uc * uc + uy * uy)) * thick);
                }
            }
            return s + 1.6 * Noise.value(seed + 1, x / 6.0, y / 4.0, z / 6.0);
        }
    }

    // ---- storm --------------------------------------------------------------------------------------------------

    /**
     * A cumulonimbus, sculpted inside its {@link StormVolume}: a flat dark base skirt; a stepped tower whose tier centres and
     * half-widths are interpolated between the volume's tiers (1.12 r down to 0.64 r, leaning downshear); flank turrets on
     * the ledges ({@link StormVolume#turretX}); cauliflower billows over the tower; an overshooting dome to
     * {@link StormVolume#elY}; a flat anvil inside the volume's anvil ellipse, thinning toward its downshear tip; and
     * mammatus lumps under the anvil when the volume says so.
     */
    public static final class Storm extends Shape {
        final double cx, cz, r, base, towerTop, elY, aBase, aFlat, reach, dirX, dirZ;
        final double skirtR, skirtH;
        final double[] nodeFrac = new double[StormVolume.TIERS + 1];
        final double[] nodeHw = new double[StormVolume.TIERS + 1];
        final double[] nodeCx = new double[StormVolume.TIERS + 1];
        final double[] nodeCz = new double[StormVolume.TIERS + 1];
        final List<Ball> balls = new ArrayList<>();
        final List<Pillar> turrets = new ArrayList<>();
        final List<Ball> mammatus = new ArrayList<>();
        final boolean hasMammatus;
        final long seed;
        final double towerHeight;
        private List<Ball> aBalls, aMamma;
        private List<Pillar> aTurrets;

        final SupercellProfile profile;

        Storm(StormVolume s) {
            this(s, null);
        }

        Storm(StormVolume s, SupercellProfile profile) {
            this.profile = profile;
            this.kind = STORM;
            this.sigma = 0.010;
            this.albedo = 0.94;
            this.fringeChance = profile == null ? FRINGE_STORM : .05;
            this.cx = coord(s.centreX(), 0);
            this.cz = coord(s.centreZ(), 0);
            this.r = positive(s.radius(), 1);
            this.base = coord(s.baseY(), 0);
            this.baseY = base;
            this.elY = Math.max(base, coord(s.elY(), base));
            this.towerTop = Math.max(base, coord(s.towerTopY(), base));
            this.towerHeight = towerTop - base;
            this.aBase = coord(s.anvilBaseY(), base);
            this.aFlat = Math.max(aBase, coord(s.anvilFlatTopY(), aBase));
            this.reach = Math.max(0, coord(s.anvilReach(), 0));
            this.dirX = s.anvilDirX();
            this.dirZ = s.anvilDirZ();
            // Seeded from the cell id, never the position: a drifting storm keeps its billows, lean and turrets.
            this.seed = s.id() * 0x9E3779B97F4A7C15L ^ 0x57A11L;
            this.hasMammatus = profile == null && s.mammatus();
            this.skirtR = 0.46 * r;
            this.skirtH = 10 + (profile == null ? .035 : .18) * towerHeight;

            // Tower nodes: the base (tier 0) and each tier top, with the tier's half-width and centre.
            nodeFrac[0] = 0;
            nodeHw[0] = s.tierHalfWidth(0);
            nodeCx[0] = s.tierCentreX(0);
            nodeCz[0] = s.tierCentreZ(0);
            for (int i = 0; i < StormVolume.TIERS; i++) {
                nodeFrac[i + 1] = StormVolume.tierTopFraction(i);
                nodeHw[i + 1] = s.tierHalfWidth(i);
                nodeCx[i + 1] = s.tierCentreX(i);
                nodeCz[i + 1] = s.tierCentreZ(i);
            }

            Rng rng = new Rng(seed);
            if (towerHeight > 0) {
                // Billows over the tower surface, larger and denser toward the top (cauliflower head).
                int n = 140;
                for (int i = 0; i < n; i++) {
                    double f = StrictMath.pow(rng.next(), 0.6);
                    double y = base + towerHeight * (0.08 + 0.9 * f);
                    double hw = tower(nodeHw, y);
                    double a = rng.range(0, Math.PI * 2);
                    double br = hw * rng.range(0.22, 0.42) * (0.8 + 0.4 * f);
                    double dist = hw * rng.range(0.7, 0.95);
                    balls.add(new Ball(tower(nodeCx, y) + StrictMath.cos(a) * dist, Math.min(y, towerTop - br * 0.5),
                            tower(nodeCz, y) + StrictMath.sin(a) * dist, br));
                }
            }
            // Overshooting dome on the updraft, its top at the volume's dome top.
            double domeR = 0.11 * r + 2;
            if (profile == null || towerTop >= aBase) {
                balls.add(new Ball(tower(nodeCx, towerTop), elY - domeR, tower(nodeCz, towerTop), domeR));
            }
            // Flank turrets on the ledges, from the volume's own turret placement.
            for (int l = 0; l < s.ledgeCount(); l++) {
                double rad = s.turretRadius(l);
                if (!(rad > 0)) {
                    continue;
                }
                for (int k = 0; k < s.turretCount(l); k++) {
                    double tx = s.turretX(l, k), tz = s.turretZ(l, k), ty = s.turretY(l);
                    turrets.add(new Pillar(tx, tz, base, ty, rad));
                    for (int b = 0; b < 3; b++) {
                        double a = rng.range(0, Math.PI * 2);
                        double el = rng.range(0.3, 1.2);
                        double br = rad * rng.range(0.4, 0.6);
                        balls.add(new Ball(tx + StrictMath.cos(a) * StrictMath.cos(el) * rad * 0.8, ty + StrictMath.sin(el) * rad * 0.8,
                                tz + StrictMath.sin(a) * StrictMath.cos(el) * rad * 0.8, br));
                    }
                }
            }
            // Mammatus: lumps under the anvil, inside its ellipse.
            if (hasMammatus && reach > 0) {
                for (int i = 0; i < 70; i++) {
                    double f = rng.range(0.1, 0.8);
                    double along = -StormVolume.ANVIL_UPWIND * reach + (StormVolume.ANVIL_DOWNSHEAR
                            + StormVolume.ANVIL_UPWIND) * reach * f;
                    double lat = StormVolume.ANVIL_HALF_ACROSS * reach * rng.range(-0.8, 0.8) * (1.0 - 0.3 * f);
                    double mr = r * rng.range(0.035, 0.06);
                    double bottom = anvilBottom(f);
                    mammatus.add(new Ball(cx + dirX * along - dirZ * lat, bottom, cz + dirZ * along + dirX * lat, mr));
                }
            }
            double ext = reach + r * 1.2;
            minX = cx - ext;
            maxX = cx + ext;
            minZ = cz - ext;
            maxZ = cz + ext;
            minY = base - 4 - (profile == null ? 0 : profile.maxDrop());
            maxY = Math.max(elY, aFlat) + 8;
        }

        /** Piecewise-linear value of a tower node table at height {@code y}, clamped to the tower. */
        private double tower(double[] node, double y) {
            if (!(towerHeight > 0)) {
                return node[0];
            }
            double f = Math.max(0, Math.min(1, (y - base) / towerHeight));
            for (int k = 0; k < StormVolume.TIERS; k++) {
                if (f <= nodeFrac[k + 1]) {
                    double t = (f - nodeFrac[k]) / (nodeFrac[k + 1] - nodeFrac[k]);
                    return node[k] + (node[k + 1] - node[k]) * t;
                }
            }
            return node[StormVolume.TIERS];
        }

        /** Bottom of the anvil at ellipse fraction {@code f} (0 upwind tip, 1 downshear tip). */
        double anvilBottom(double f) {
            return aBase + (aFlat - aBase) * 0.45 * smoothstep(f);
        }

        @Override
        public void window(double x0, double x1, double z0, double z1) {
            double pad = 0.02 * r + 4;
            aBalls = near(balls, Ball::x, Ball::z, Ball::r, x0, x1, z0, z1, pad);
            aMamma = near(mammatus, Ball::x, Ball::z, Ball::r, x0, x1, z0, z1, pad);
            aTurrets = near(turrets, Pillar::x, Pillar::z, Pillar::r, x0, x1, z0, z1, pad);
        }

        @Override
        public void clearWindow() {
            aBalls = null;
            aMamma = null;
            aTurrets = null;
        }

        @Override
        public double sdf(double x, double y, double z) {
            if (y < base) {
                return y - base + (profile == null ? 0 : profile.drop(x - cx, z - cz));
            }
            List<Ball> bs = aBalls != null ? aBalls : balls;
            List<Ball> ms = aMamma != null ? aMamma : mammatus;
            List<Pillar> ts = aTurrets != null ? aTurrets : turrets;
            double s = -1e9;
            // Base skirt: the wide flat dark base (rain-free base and shelf).
            double dxs = (x - cx) / skirtR, dys = (y - base) / skirtH, dzs = (z - cz) / skirtR;
            if (profile != null) {
                double along = dxs * dirX + dzs * dirZ;
                dzs = dzs * dirX - dxs * dirZ;
                dxs = along;
                dxs = (dxs + .18) * 1.15;
                dzs *= 1.5;
            }
            s = Math.max(s, (1 - Math.sqrt(dxs * dxs + dys * dys + dzs * dzs)) * skirtH);
            // Stepped tower trunk, interpolated between the volume's tiers.
            if (towerHeight > 0 && y <= towerTop) {
                double hw = tower(nodeHw, y);
                double dh = StrictMath.hypot(x - tower(nodeCx, y), z - tower(nodeCz, y));
                double trunk = hw * 0.82 - dh;
                s = Math.max(s, Math.min(trunk, towerTop - 0.12 * r - y));
            }
            for (Pillar p : ts) {
                s = Math.max(s, pillar(p, x, y, z));
            }
            for (Ball b : bs) {
                s = Math.max(s, ball(b, x, y, z));
            }
            // Anvil: the volume's ellipse, with a flat base and top that thin toward the downshear tip.
            if (profile != null) {
                // Keep the volume continuous through the top tier. Heavy noise can otherwise
                // exceed the entire anvil thickness and punch holes through a one-voxel lid.
                double dx = x - cx, dz = z - cz;
                double plume = -1e9;
                if (y <= towerTop) {
                    double radial = StrictMath.hypot(x - tower(nodeCx, y), z - tower(nodeCz, y));
                    plume = Math.min(.72 * tower(nodeHw, y) - radial, towerTop - y);
                }
                if (y >= aBase - .07 * r && y < aFlat) {
                    double depth = profile.canopy(dx, dz);
                    if (depth > 0) plume = Math.max(plume, Math.min(aFlat - profile.roll(depth) - y, y - aFlat + profile.roll(depth) + depth));
                }
                if (y <= base + skirtH && profile.drop(dx, dz) > 0) plume = Math.max(plume, skirtH - (y - base));
                double noise = Math.min(4, .008 * r) * Noise.value(seed + 3, x / (.05 * r), y / 30, z / (.05 * r));
                return Math.min(elY - y, Math.max(plume, s + noise * Math.min(1, (y - base) / 44)));
            }
            if (reach > 0 && y >= aBase - r * 0.07 && y <= aFlat + 1) {
                AtmosMath.Vec2 p = CellShape.alongAcross(x - cx, z - cz, dirX, dirZ);
                double semiAlong = 0.5 * (StormVolume.ANVIL_DOWNSHEAR + StormVolume.ANVIL_UPWIND) * reach;
                double centreAlong = 0.5 * (StormVolume.ANVIL_DOWNSHEAR - StormVolume.ANVIL_UPWIND) * reach;
                double semiAcross = StormVolume.ANVIL_HALF_ACROSS * reach;
                double u = (p.x() - centreAlong) / semiAlong;
                double v = p.z() / semiAcross;
                double ellipse = (1 - Math.sqrt(u * u + v * v)) * Math.min(semiAlong, semiAcross);
                double f = Math.max(0, Math.min(1, (p.x() + StormVolume.ANVIL_UPWIND * reach)
                        / ((StormVolume.ANVIL_DOWNSHEAR + StormVolume.ANVIL_UPWIND) * reach)));
                double bottom = anvilBottom(f);
                double topS = aFlat - (aFlat - aBase) * (0.25 + 0.2 * f);
                double vert = Math.min(y - bottom, topS - y);
                s = Math.max(s, Math.min(ellipse, vert));
                for (Ball m : ms) {
                    s = Math.max(s, ball(m, x, y, z));
                }
            }
            double n = (0.012 * r) * Noise.value(seed + 3, x / (0.05 * r), y / 30.0, z / (0.05 * r));
            return s + n;
        }
    }
}
