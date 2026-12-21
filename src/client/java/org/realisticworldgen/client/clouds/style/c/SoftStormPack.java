package org.realisticworldgen.client.clouds.style.c;

import org.realisticworldgen.client.VortexFeed;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.FunnelDeck;
import org.realisticworldgen.client.clouds.FunnelGeometry;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * CR17 amendment of CR16's storm packing: the style C reference's whole convective cell ({@code SoftCloudField.Storm}
 * on branch {@code clouds/style-c}) for {@code rwg_cloud_march.fsh}. CR16's bubble texture carries the body and tower
 * bubbles; its header {@code (cx, cz, baseY, E)} cannot carry the anvil or the flanking line, so this class adds the
 * <b>storm texture</b> ({@code CloudStorms}) and fills both.
 *
 * <h2>Storm texture</h2>
 * RGBA32F, {@link #ROW_TEXELS} wide and {@link SoftFieldPack#BUBBLE_SLOTS} tall; row {@code slot} is the storm whose
 * bubbles are row {@code slot} of the bubble texture.
 * <pre>
 *  t 0   (cx, cz, baseY, exag)            exag 1 or more marks the slot as used; 0 is an empty slot
 *  t 1   (topY, anvilBase, anvilTop, overshoot)
 *  t 2   (reach, towerR, hs, flank count)  hs = sqrt(exag), the horizontal apparent scale of the column
 *  t 3   (ax, az, mx, mz)                  unit anvil direction and motion (or wall offset when t42.z > 0)
 *  t 4 + 12 k   flank congestus k (0 to 2): a {@link SoftCloudRecords} record whose centre is relative to (cx, cz)
 *  t 40, 41     CR18: the rain shaft and the game path's extras ({@link #T_SHAFT})
 *  t 42         CR18 fix round 1: the voxel tiers ({@link #T_TIER})
 * </pre>
 *
 * <p>{@link #build} is the reference's {@code Storm} constructor and {@code buildBubbles}, exactly: the flanking line
 * steps down on the right rear of the motion, and the body, tower, turrets and overshooting dome are a list of ellipsoid
 * bubbles in the space where the query point's horizontal offset is divided by {@code hs}. The bubbles go into the CR16
 * bubble texture through {@link SoftFieldPack#packStorm}; a storm with more than
 * {@link SoftFieldPack#BUBBLES_PER_STORM} bubbles loses the rest, counted.
 *
 * <p>No sampler, world or GPU calls. Nothing throws on a numeric range.
 */
public final class SoftStormPack {
    /** Texels in one storm row: four parameter texels, three flank records, then CR18's two rain-shaft texels. */
    public static final int FLANKS = 3;
    public static final int T_FLANK = 4;
    /**
     * CR18: the storm's rain shaft and its game-path extras, two texels after the flanks:
     * {@code t 40 (shaftX, shaftZ, radius, intensity)} and {@code t 41 (groundY, baseCoreY, hidden steps, noise seed)}.
     * Radius 0 is no shaft. Hidden steps 0 to 3 dim the whole storm in thirds (the 24 to 26 km dissolve); the noise seed
     * is the low 24 bits of the storm's stable id, exact in a float. A reference parity row leaves both texels zero: no
     * shaft, fully drawn, and the march's reference mode never reads the seed.
     */
    public static final int T_SHAFT = T_FLANK + FLANKS * SoftCloudRecords.TEXELS;
    /**
     * CR18 fix round 1: the storm's voxel tiers and optional wall cloud: {@code t 42 (tower code, anvil code, drop, radius)},
     * each a {@link StyleCTiers#code} (0: no tier, the walk's own voxel). The tower code covers the bubbles and the
     * flanking line; the anvil has its own, as it reaches kilometres farther. CR18 fix round 2: each is chosen from its
     * part's <b>nearest</b> point ({@link StyleCTiers#chooseNear}) and sampled at {@code max(tier, walk voxel)}.
     */
    public static final int T_TIER = T_SHAFT + 2;
    public static final int ROW_TEXELS = T_TIER + 1;
    private static final int STORM_FLOATS = ROW_TEXELS * SoftFieldPack.BUBBLE_SLOTS * 4;
    /** Mask of the storm noise seed kept in {@code t41.w}: 24 bits, exact in a float. */
    public static final long NOISE_SEED_MASK = 0xFFFFFFL;
    /** Seeds of the reference: the tower billow, the anvil sag, the anvil streaks, the first flank cloud. */
    public static final long SEED_TOWER = 0x70E1L;
    public static final long SEED_SAG = 0x3A33L;
    public static final long SEED_STREAK = 0xA411L;
    public static final long SEED_FLANK = 0xF1A4L;

    private static final AtomicLong CLAMPED = new AtomicLong();

    private SoftStormPack() {}

    /** A new, zeroed storm texture: {@code ROW_TEXELS × BUBBLE_SLOTS × 4} floats. */
    public static float[] newStormTexture() {
        return new float[STORM_FLOATS];
    }

    /** The float index of channel {@code channel} of texel {@code t} in row {@code slot}; -1 outside (counted). */
    public static int channel(int slot, int t, int channel) {
        if (slot < 0 || slot >= SoftFieldPack.BUBBLE_SLOTS || t < 0 || t >= ROW_TEXELS || channel < 0 || channel > 3) {
            CLAMPED.incrementAndGet();
            return -1;
        }
        return (slot * ROW_TEXELS + t) * 4 + channel;
    }

    /** One flanking congestus: centre, radius, height and seed (its base is the storm's base). */
    public record Flank(double x, double z, double radius, double height, long seed) {}

    /** One storm, as the reference builds it: the scalar parameters, the bubbles and the flanking line. */
    public static final class Storm {
        public final double cx, cz, r, baseY, topY, anvilBase, anvilTop, overshoot, reach, ax, az, mx, mz, phi, towerR;
        public final double exag, hs;
        public final List<SoftFieldPack.StormBubble> bubbles;
        public final List<Flank> flank;

        Storm(double cx, double cz, double r, double baseY, double topY, double anvilBase, double anvilTop,
              double overshoot, double reach, double ax, double az, double mx, double mz, double phi, double towerR,
              double exag, double hs, List<SoftFieldPack.StormBubble> bubbles, List<Flank> flank) {
            this.cx = cx;
            this.cz = cz;
            this.r = r;
            this.baseY = baseY;
            this.topY = topY;
            this.anvilBase = anvilBase;
            this.anvilTop = anvilTop;
            this.overshoot = overshoot;
            this.reach = reach;
            this.ax = ax;
            this.az = az;
            this.mx = mx;
            this.mz = mz;
            this.phi = phi;
            this.towerR = towerR;
            this.exag = exag;
            this.hs = hs;
            this.bubbles = bubbles;
            this.flank = flank;
        }
    }

    /**
     * The reference's bubble seed for a storm at ({@code cx}, {@code cz}): {@code mix((long) cx, (long) cz, 0xCB)}. The
     * reference could hash by position because its storms never move; in the game a storm moves and is repacked every
     * frame, so the game passes a stable id instead (the {@code StormVolume} or cell-view id) and only the reference
     * parity scene calls this.
     */
    public static long referenceSeed(double cx, double cz) {
        return SoftNoise64.mix((long) cx, (long) cz, 0xCB);
    }

    /** The reference's own flank seeds: {@link #SEED_FLANK} + k. Used by the parity scene so the picture matches exactly. */
    public static long[] referenceFlankSeeds() {
        return new long[]{SEED_FLANK, SEED_FLANK + 1, SEED_FLANK + 2};
    }

    /** The seed of flank tower {@code k} of a storm: {@code mix(stormSeed, k, SEED_FLANK)}, so towers differ per storm. */
    public static long flankSeed(long stormSeed, int k) {
        return SoftNoise64.mix(stormSeed, k, SEED_FLANK);
    }

    /**
     * {@link #build(long, long[], double, double, double, double, double, double, double, double, double, double, double,
     * double, double, double, double)} with the flank seeds derived from {@code stormSeed} (the game's path).
     */
    public static Storm build(long stormSeed, double cx, double cz, double r, double baseY, double topY,
                              double anvilBase, double anvilTop, double overshoot, double spread, double ax, double az,
                              double mx, double mz, double phi, double apparent) {
        return build(stormSeed, null, cx, cz, r, baseY, topY, anvilBase, anvilTop, overshoot, spread, ax, az, mx, mz, phi,
                apparent);
    }

    /**
     * The reference's {@code new Storm(...)} followed by {@code setApparentHeight(apparent)} when {@code apparent} is
     * above 1 (pass 1 for the physical heights). {@code spread} is the anvil reach in cell radii; {@code (ax, az)} the
     * anvil direction and {@code (mx, mz)} the motion, both normalised here as the reference does.
     *
     * <p>{@code stormSeed} is the storm's <b>stable</b> identity (the game passes the {@code StormVolume} or cell-view
     * id): every bubble of the tower hashes from it and from nothing positional, so the tower is the same shape wherever
     * the storm is, and a moving storm never reshuffles. {@code flankSeeds} are the three flank towers' seeds; null
     * derives them as {@link #flankSeed}. Only the reference parity scene passes {@link #referenceSeed} and
     * {@link #referenceFlankSeeds}.
     */
    public static Storm build(long stormSeed, long[] flankSeeds, double cx, double cz, double r, double baseY,
                              double topY, double anvilBase, double anvilTop, double overshoot, double spread,
                              double ax, double az, double mx, double mz, double phi, double apparent) {
        double reach = spread * r;
        double al = Math.hypot(ax, az);
        double ux = ax / al;
        double uz = az / al;
        double ml = Math.hypot(mx, mz);
        double vx = mx / ml;
        double vz = mz / ml;
        double towerR = 0.14 * r;
        double rx = -vz;
        double rz = vx;
        double dirX = -vx * 0.5 + rx * 0.866;
        double dirZ = -vz * 0.5 + rz * 0.866;
        double depth = topY - baseY;
        double[][] f = {{1.55, 0.58, 0.48}, {2.55, 0.46, 0.34}, {3.40, 0.36, 0.22}};
        List<Flank> flank = new ArrayList<>();
        int k = 0;
        for (double[] e : f) {
            double d = e[0] * towerR;
            long fs = flankSeeds != null && flankSeeds.length > k ? flankSeeds[k] : flankSeed(stormSeed, k);
            flank.add(new Flank(cx + dirX * d, cz + dirZ * d, e[1] * towerR, e[2] * depth, fs));
            k++;
        }
        double exag = 1;
        double hs = 1;
        if (apparent != 1) {
            exag = Math.max(1, apparent);
            hs = Math.sqrt(exag);
        }
        List<SoftFieldPack.StormBubble> bubbles = bubbles(stormSeed, cx, cz, baseY, topY, anvilBase, anvilTop, overshoot, towerR,
                exag, hs, depth);
        return new Storm(cx, cz, r, baseY, topY, anvilBase, anvilTop, overshoot, reach, ux, uz, vx, vz, phi, towerR, exag,
                hs, bubbles, flank);
    }

    /** The reference's {@code buildBubbles}: body ring, tower levels, turrets and the overshooting dome. */
    static List<SoftFieldPack.StormBubble> bubbles(long stormSeed, double cx, double cz, double baseY, double topY, double anvilBase,
                                                  double anvilTop, double overshoot, double towerR, double exag,
                                                  double hs, double depth) {
        List<SoftFieldPack.StormBubble> list = new ArrayList<>();
        long seed = stormSeed;
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI * 2 / 7 + SoftNoise64.unit(seed, i, 1) * 0.6;
            double d = i == 7 ? 0 : (1.05 + 0.35 * SoftNoise64.unit(seed, i, 2)) * towerR;
            double rr = (0.85 + 0.30 * SoftNoise64.unit(seed, i, 3)) * towerR;
            double top = (0.22 + 0.16 * SoftNoise64.unit(seed, i, 4)) * depth * exag;
            double centre = baseY + 0.30 * top;
            list.add(new SoftFieldPack.StormBubble(cx + Math.cos(a) * d, centre, cz + Math.sin(a) * d, rr, top * 0.70));
        }
        double levelH = 0.75 * towerR * hs;
        double start = baseY + 0.20 * depth * exag;
        double end = baseY + (anvilBase + 0.5 * (anvilTop - overshoot - anvilBase) - baseY) * exag;
        int levels = Math.max(2, (int) Math.ceil((end - start) / levelH));
        for (int l = 0; l < levels; l++) {
            double yc = start + (l + 0.5) * (end - start) / levels;
            double hf = (yc - baseY) / (depth * exag);
            double rr = towerR * (1.05 - 0.30 * hf);
            for (int j = 0; j < 2; j++) {
                double a = SoftNoise64.unit(seed, 100 + l, j) * Math.PI * 2;
                double off = (0.25 + 0.30 * SoftNoise64.unit(seed, 200 + l, j)) * rr;
                double rad = rr * (0.62 + 0.22 * SoftNoise64.unit(seed, 300 + l, j));
                double hh = (end - start) / levels * (0.80 + 0.30 * SoftNoise64.unit(seed, 400 + l, j));
                list.add(new SoftFieldPack.StormBubble(cx + Math.cos(a) * off, yc, cz + Math.sin(a) * off, rad, hh));
            }
        }
        int turrets = 10 + (int) Math.round(18 * (end - start) / Math.max(1, 6 * towerR));
        for (int t = 0; t < turrets; t++) {
            double yc = start + SoftNoise64.unit(seed, 500 + t, 1) * (end - start);
            double hf = (yc - baseY) / (depth * exag);
            double rr = towerR * (1.05 - 0.30 * hf);
            double a = SoftNoise64.unit(seed, 500 + t, 2) * Math.PI * 2;
            double rad = rr * (0.32 + 0.22 * SoftNoise64.unit(seed, 500 + t, 3));
            double off = rr * 0.78;
            list.add(new SoftFieldPack.StormBubble(cx + Math.cos(a) * off, yc, cz + Math.sin(a) * off, rad, rad * 0.85 * hs));
        }
        double domeH = (Math.max(overshoot, 4) + 0.04 * depth) * exag;
        list.add(new SoftFieldPack.StormBubble(cx, baseY + (topY - baseY) * exag - domeH, cz, 0.62 * towerR, domeH));
        return list;
    }

    /**
     * Writes storm {@code s} into row {@code slot} of both textures: its bubbles through {@link SoftFieldPack#packStorm}
     * and its parameters and flank records into {@code storms}. Returns the count of values replaced or bubbles dropped
     * (0 for a clean storm); an out-of-range slot writes nothing and returns 1.
     */
    public static int pack(Storm s, int slot, float[] bubbles, float[] storms) {
        if (slot < 0 || slot >= SoftFieldPack.BUBBLE_SLOTS || storms == null || storms.length < STORM_FLOATS) {
            CLAMPED.incrementAndGet();
            return 1;
        }
        int replaced = SoftFieldPack.packStorm(bubbles, slot, s.cx, s.cz, s.baseY, s.exag, s.bubbles);
        int row = channel(slot, 0, 0);
        Arrays.fill(storms, row, row + ROW_TEXELS * 4, 0f);
        float[] v = {(float) s.cx, (float) s.cz, (float) s.baseY, (float) s.exag,
                (float) s.topY, (float) s.anvilBase, (float) s.anvilTop, (float) s.overshoot,
                (float) s.reach, (float) s.towerR, (float) s.hs, s.flank.size(),
                (float) s.ax, (float) s.az, (float) s.mx, (float) s.mz};
        for (int i = 0; i < v.length; i++) {
            if (!Float.isFinite(v[i])) {
                v[i] = 0;
                replaced++;
                CLAMPED.incrementAndGet();
            }
        }
        System.arraycopy(v, 0, storms, row, v.length);
        // Each flank record goes into a one-cell grid of its own whose origin is the storm centre, then is copied in.
        for (int k = 0; k < Math.min(FLANKS, s.flank.size()); k++) {
            Flank fl = s.flank.get(k);
            SoftCloudRecords.Grid one = SoftCloudRecords.newGrid(s.cx, s.cz, 1, 1);
            if (SoftCloudRecords.write(one, 0, 0, fl.x(), fl.z(), fl.radius(), fl.height(), s.baseY,
                    SoftCloudRecords.NO_LAYER_TOP, fl.seed())) {
                System.arraycopy(one.data, 0, storms, channel(slot, T_FLANK + k * SoftCloudRecords.TEXELS, 0),
                        SoftCloudRecords.TEXELS * 4);
            } else {
                replaced++;
            }
        }
        return replaced;
    }

    /**
     * CR18: writes the game-path texels of row {@code slot} (call after {@link #pack}, which clears them): the rain shaft
     * ({@code RainShaft}: centre, radius already widened by the storm's {@code sqrt E}, intensity 0 to 1, ground and
     * core top), the storm's hidden opacity steps (0 to 3) and its noise seed. A non-finite or non-positive radius writes
     * no shaft. Returns the count of values replaced.
     */
    public static int packShaft(float[] storms, int slot, double x, double z, double radius, double intensity,
                                double groundY, double baseCoreY, int hidden, long stormSeed) {
        int at = channel(slot, T_SHAFT, 0);
        if (at < 0 || storms == null || storms.length < STORM_FLOATS) {
            return 1;
        }
        int replaced = 0;
        float[] v = {(float) x, (float) z, (float) radius, (float) Math.max(0, Math.min(1, intensity)),
                (float) groundY, (float) baseCoreY, Math.max(0, Math.min(3, hidden)), (float) (stormSeed & NOISE_SEED_MASK)};
        for (int i = 0; i < v.length; i++) {
            if (!Float.isFinite(v[i])) {
                v[i] = 0;
                replaced++;
                CLAMPED.incrementAndGet();
            }
        }
        if (!(v[2] > 0) || !(v[5] > v[4])) {
            // No shaft: a zero radius (the march's test), the rest kept.
            v[2] = 0;
        }
        System.arraycopy(v, 0, storms, at, v.length);
        return replaced;
    }

    /** CR18 fix round 1: writes row {@code slot}'s tier texel (call after {@link #pack}, which clears it). */
    public static void packTiers(float[] storms, int slot, float towerCode, float anvilCode) {
        int at = channel(slot, T_TIER, 0);
        if (at < 0 || storms == null || storms.length < STORM_FLOATS) {
            return;
        }
        storms[at] = Float.isFinite(towerCode) ? towerCode : 0;
        storms[at + 1] = Float.isFinite(anvilCode) ? anvilCode : 0;
        storms[at + 2] = 0;
        storms[at + 3] = 0;
    }

    /** Lean and broaden the upper updraft into the anvil. Move the existing bubbles so the ray skip
     * and the light samples see exactly the same silhouette. Keep the root and flank positions fixed. */
    static void shear(Storm s, int kind, double w, double liveTop, int slot, float[] bubbles) {
        if (kind != CloudCell.KIND_THUNDER && kind != CloudCell.KIND_SUPERCELL
                && kind != CloudCell.KIND_COMMANDED) return;
        double power = Math.clamp((w - 9) / 23, 0, 1);
        if (!(s.topY > s.baseY)) return;
        double depth = s.topY - s.baseY;
        double lean = power * Math.min(.78 * s.towerR, .38 * depth);
        double live = Math.clamp((liveTop - s.baseY) / depth, .5, 1);
        int row = slot * SoftFieldPack.BUBBLE_ROW_TEXELS * 4;
        // First eight form the body, the remaining lobes form the turrets and dome.
        int count = Math.min(s.bubbles.size(), SoftFieldPack.BUBBLES_PER_STORM);
        for (int i = 8; i < count; i++) {
            int k = row + (1 + 2 * i) * 4;
            double h = Math.clamp((bubbles[k + 1] - s.baseY) / (s.exag * depth), 0, 1);
            double offset = lean * h * h;
            bubbles[k] += (float) (s.ax * offset);
            bubbles[k + 2] += (float) (s.az * offset);
            bubbles[k + 3] *= (float) (1 + .22 * h * power);
            // Tall turrets on shallow, wide cells used to be sliced flat by the height gate.
            // Fit them below the reported top. Leave the last dome as the highest lobe.
            double height = depth * s.exag * live;
            double half = Math.min(.38 * height, bubbles[k + 4] * live);
            boolean dome = i == s.bubbles.size() - 1;
            if (dome) bubbles[k + 3] *= (float) (live * live);
            double ceiling = dome ? height * live : height * (.84 + .12 * h);
            bubbles[k + 1] = (float) (s.baseY + Math.min(height * h, ceiling - half));
            bubbles[k + 4] = (float) half;
        }
    }

    /** Vortex packets carry no parent id. Match an actual tornado to the closest packed core within
     * the birth offset (0.25 back, 0.30 across) plus wobble. A thunder cell alone never makes a wall.
     * Use the same interpolated position as StormFunnelRenderer, including across camera-frame shifts. */
    static void walls(float[] rows, int count, List<VortexFeed.Item> axes, double partial,
                      double offX, double offZ, boolean lookE) {
        for (int i = 0; i < axes.size(); i++) {
            var a = axes.get(i);
            if (a.kind != FunnelGeometry.KIND_TORNADO || !(a.alpha > 0 && a.rc > 0 && a.vmax > 0)
                    || !Double.isFinite(a.groundY)) continue;
            double x = a.prevAx + (a.ax - a.prevAx) * partial - offX;
            double z = a.prevAz + (a.az - a.prevAz) * partial - offZ;
            int best = -1;
            double nearest = Double.POSITIVE_INFINITY;
            for (int slot = 0; slot < count; slot++) {
                int row = channel(slot, 0, 0);
                double dx = x - rows[row], dz = z - rows[row + 1];
                double d2 = dx * dx + dz * dz;
                double limit = 3.3 * rows[row + 9];
                if (d2 < nearest && d2 < limit * limit && rows[row + 4] > rows[row + 2] + 20
                        && rows[row + T_TIER * 4 + 3] > 0 && rows[row + T_TIER * 4 + 2] == 0) {
                    best = row;
                    nearest = d2;
                }
            }
            if (best < 0) continue;
            double base = rows[best + 2];
            double funnelTop = a.baseY > a.groundY + 20 ? a.baseY : a.groundY + 120;
            if (lookE) funnelTop = FunnelDeck.top(funnelTop, a.groundY, a.deckBaseY);
            double strength = Math.clamp(a.alpha * a.windFactor(), 0, 1);
            double drop = Math.min(Math.min(48, rows[best + 4] - base), Math.min(base - a.groundY - 20,
                    Math.max(base - funnelTop + 6, 8 + .35 * a.vmax))) * strength;
            if (!(drop > 0)) continue;
            // Motion was consumed while laying out the flanks. Reuse its two floats only on linked rows.
            rows[best + 14] = (float) (x - rows[best]);
            rows[best + 15] = (float) (z - rows[best + 1]);
            rows[best + T_TIER * 4 + 2] = (float) drop;
            rows[best + T_TIER * 4 + 3] = (float) Math.min(rows[best + T_TIER * 4 + 3], 48 + 2 * a.rc);
        }
    }

    /** Number of inputs clamped or refused since the process started. */
    public static long clampedInputs() {
        return CLAMPED.get();
    }
}
