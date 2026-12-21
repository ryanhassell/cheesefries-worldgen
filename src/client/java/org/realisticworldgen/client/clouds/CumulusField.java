package org.realisticworldgen.client.clouds;

import org.realisticworldgen.planet.atmosphere.AtmosMath;

import java.util.Arrays;
import java.util.List;

/**
 * Placement of the cumulus clouds (CLOUD-RENDERER design 1.3), shared by every style.
 *
 * <p>The field lives in cloud space (world minus the layer's accumulated drift), so drift never reshuffles it. One
 * candidate cloud per 180-block grid cell has its centre in the middle 76% of the cell. It exists while its hashed
 * threshold {@code h} is below {@code p · cluster}: {@code p} is the birth chance solved from the column's cover, and
 * {@code cluster} is a 1.4 km value noise scaled to 0.2 to 1.8, so clouds come in groups.
 *
 * <p>Growth is {@code g = smoothstep(h, h + 0.08, p · cluster)}, which is continuous in cover. Each cell re-draws its
 * threshold once per hashed life of 10 to 20 minutes, staggered per cell; the re-draw crossfades over
 * {@link #LIFE_BLEND_TICKS} ticks before the wrap, so a steady sky churns without any cloud popping.
 *
 * <p><b>Cover calibration.</b> The birth chance is solved over a 2.4 km reference patch at the cloud-space origin, on a
 * 12-block sample grid. Each sample is covered by a cloud when a cell's disk of radius {@code R} contains it, and a
 * cell with birth chance {@code q} is present with probability {@code min(1, q)}. The area fraction is therefore the
 * expectation {@code 1 − Π(1 − present_j)} over the disks covering the sample, averaged over the patch. It is solved by
 * bisection for each of 65 nodes at 1/64 cover steps, and {@link #birthChance} interpolates between nodes so the birth
 * chance, and with it growth, is continuous in cover.
 *
 * <p>The patch's own cluster values are not used. A 2.4 km patch spans too few of the 1.4 km cluster cells (its local
 * cluster mean ranged from 0.67 to 1.15 across seeds), so the solve draws each cell's cluster from the world's cluster
 * distribution instead: the sorted values of a 48 km square, indexed by the cell's rank hash. The patch then fixes the
 * geometry and the world fixes the cluster statistics.
 *
 * <p><b>Accuracy.</b> The ±0.02 target holds for the expected cover over the 2.4 km patch. A 20 km square's realised
 * cover is one draw of the 1.4 km cluster noise, which is spatially correlated, so it can differ from its target by up
 * to about 0.09 for a single seed (0.083 at cover 0.5 in 50 seeds measured). The mean over seeds reads low by up to
 * about 0.015 at covers 0.35 and 0.5. Both figures are checked by {@code CumulusFieldTests}.
 *
 * <p><b>Limit.</b> One cloud per cell with the design's radii cannot cover more than about {@link #maxCover()} of the
 * sky (about 0.59 to 0.72 by seed over 50 seeds). Covers above that saturate at the maximum. Cover above the usable
 * range belongs to the deck layers. The atmosphere's cumulus type stops at a cover of 0.35, so it never reaches the
 * limit.
 *
 * <p>Pure: it imports only {@code java.*} and the planet's atmosphere maths, so focused tests run without Minecraft. It
 * is not thread-safe for concurrent use of the calibration; the calibration methods are synchronised.
 */
public final class CumulusField {
    /** Grid cell size in blocks (design 1.3). */
    public static final double CELL = 180.0;
    /** The centre of a cloud sits in the middle 76% of its cell: from 12% to 88% of the cell width. */
    public static final double CENTRE_MIN = 0.12;
    public static final double CENTRE_SPAN = 0.76;
    /** Footprint radius range in blocks. */
    public static final double RADIUS_MIN = 24.0;
    public static final double RADIUS_MAX = 140.0;
    /** Depth range in blocks, before the cap of the slab top. */
    public static final double DEPTH_MIN = 38.0;
    public static final double DEPTH_MAX = 96.0;
    /** Cluster noise lattice spacing in blocks (1.4 km) and its output range. */
    public static final double CLUSTER_CELL = 1400.0;
    public static final double CLUSTER_MIN = 0.2;
    public static final double CLUSTER_MAX = 1.8;
    /** Side of the square reference patch used for the cover solve, in blocks. */
    public static final double PATCH = 2400.0;
    /** Sample spacing on the reference patch, in blocks. */
    public static final double PATCH_STEP = 12.0;
    /** Calibration nodes: one per 1/64 of cover. */
    public static final int COVER_NODES = 64;
    /** Birth chance that saturates every cell: {@code min(1, p · 0.2) = 1} for all clusters at p = 5. */
    public static final double P_SATURATED = 1.0 / CLUSTER_MIN;
    /** Width of the growth smoothstep, in units of {@code p · cluster}. */
    public static final double GROWTH_WIDTH = 0.08;
    /** Hashed life range, in ticks: 10 to 20 minutes. */
    public static final double LIFE_MIN_TICKS = 12000.0;
    public static final double LIFE_MAX_TICKS = 24000.0;
    /** Length of the crossfade between a cell's old and new threshold draws, in ticks, before each life wrap. */
    public static final double LIFE_BLEND_TICKS = 2400.0;
    /** Largest span, in blocks, one {@link #collect} call accepts. Tiles are 768 blocks. */
    public static final double MAX_SPAN = 32768.0;

    private static final long S_CELL = 0x7C0D_0001_0000_0001L;
    private static final long S_JX = 0x7C0D_0002_0000_0002L;
    private static final long S_JZ = 0x7C0D_0003_0000_0003L;
    private static final long S_RADIUS = 0x7C0D_0004_0000_0004L;
    private static final long S_DEPTH = 0x7C0D_0005_0000_0005L;
    private static final long S_LIFE = 0x7C0D_0006_0000_0006L;
    private static final long S_PHASE = 0x7C0D_0007_0000_0007L;
    private static final long S_HIT = 0x7C0D_0008_0000_0008L;
    private static final long S_CLUSTER = 0x7C0D_0009_0000_0009L;
    private static final long S_RANK = 0x7C0D_000A_0000_000AL;

    private final long seed;
    private final double[] nodes = new double[COVER_NODES + 1];
    /** Sorted cluster values of the 9.6 km reference square, fixed at construction (see {@link #worldClusterQuantiles}). */
    private final double[] worldClusters;

    /**
     * Patch solve data, built on first use: for each sample, the covering cells' world-distribution clusters and their
     * life-crossfade fractions {@code w}, flattened. {@code patchOffset[s]} to {@code patchOffset[s + 1]} is sample
     * {@code s}.
     */
    private int[] patchOffset;
    private double[] patchCluster;
    private double[] patchBlend;

    /**
     * @param seed the field's seed; the cloud source's {@code sourceId} is the natural choice, so a world change
     *             reshuffles the clouds
     */
    public CumulusField(long seed) {
        this.seed = seed;
        Arrays.fill(nodes, Double.NaN);
        this.worldClusters = worldClusterQuantiles(this);
    }

    /** The seed this field was built with. */
    public long seed() {
        return seed;
    }

    /**
     * The cluster noise at a cloud-space point: 0.2 to 1.8, with mean about 1 over large areas.
     * A NaN coordinate gives the mean, 1.
     */
    public double clusterAt(double x, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(z)) {
            return 1.0;
        }
        double u = x / CLUSTER_CELL;
        double v = z / CLUSTER_CELL;
        long i = (long) Math.floor(u);
        long j = (long) Math.floor(v);
        double fu = quintic(u - i);
        double fv = quintic(v - j);
        double a = AtmosMath.unit(seed, S_CLUSTER, i, j);
        double b = AtmosMath.unit(seed, S_CLUSTER, i + 1, j);
        double c = AtmosMath.unit(seed, S_CLUSTER, i, j + 1);
        double d = AtmosMath.unit(seed, S_CLUSTER, i + 1, j + 1);
        double n = lerp(lerp(a, b, fu), lerp(c, d, fu), fv);
        return CLUSTER_MIN + (CLUSTER_MAX - CLUSTER_MIN) * n;
    }

    /**
     * The birth chance {@code p} for a column cover in [0, 1]: linear between the calibrated 1/64 nodes. Non-decreasing
     * in the cover. A NaN cover gives 0; a cover above {@link #maxCover()} gives {@link #P_SATURATED}.
     */
    public synchronized double birthChance(double cover) {
        double c = Double.isNaN(cover) ? 0.0 : Math.max(0.0, Math.min(1.0, cover));
        double u = c * COVER_NODES;
        int k = (int) Math.floor(u);
        if (k >= COVER_NODES) {
            return node(COVER_NODES);
        }
        double f = u - k;
        return (1.0 - f) * node(k) + f * node(k + 1);
    }

    /**
     * The largest area fraction one cloud per cell can reach over the reference patch (every cell present). A cover
     * above this saturates.
     */
    public synchronized double maxCover() {
        buildPatch();
        return expectedCover(P_SATURATED);
    }

    /**
     * The expected area fraction over the reference patch at birth chance {@code p}. Monotone non-decreasing in {@code p}.
     * Exposed for the calibration tests and the preview.
     *
     * <p>A cell present with probability {@code q} is seen with probability {@code q} outside its life crossfade. Inside
     * the crossfade (a fraction {@code w} of its life) it is the union of the old and new draws, {@code 1 − (1 − q)²};
     * so its time-averaged presence is {@code q + w · q · (1 − q)}, which is what the solve uses.
     */
    public synchronized double expectedCover(double p) {
        buildPatch();
        double sum = 0;
        int samples = patchOffset.length - 1;
        for (int s = 0; s < samples; s++) {
            double none = 1.0;
            for (int k = patchOffset[s]; k < patchOffset[s + 1]; k++) {
                double q = p * patchCluster[k];
                if (q >= 1.0) {
                    none = 0.0;
                    break;
                }
                double present = q + patchBlend[k] * q * (1.0 - q);
                none *= 1.0 - present;
            }
            sum += 1.0 - none;
        }
        return samples == 0 ? 0.0 : sum / samples;
    }

    /**
     * The cumulus clouds of a cloud-space rectangle, at a tick, with the world drift applied.
     *
     * <p>Only clouds whose cloud-space centre lies in {@code [x0, x1) × [z0, z1)} are added, so a tile owns the clouds
     * whose centres it holds. Each column's cover and slab come from {@code source.layers} at the cloud's world centre;
     * a cloud exists only where the column's low type is {@link LayerStack#CUMULUS} with positive cover. Its depth is
     * capped by the slab top. Only clouds with a growth above 0 are added.
     *
     * <p><b>Continuity contract for the caller.</b> Growth is continuous in cover, but it is not slew-limited here. At a
     * fixed cover the largest per-tick growth change is about 0.0006. If the cover changes by {@code δ} per tick, growth
     * changes by about {@code 52 · δ} per tick (measured at a ramp of 1e-4 per tick: 0.0052 per tick). The caller, the
     * cloud scene (CR5 and later), must therefore slew the cover it passes in to at most 2e-5 per tick, which keeps growth
     * under about 0.001 per tick. The field itself does not check this.
     *
     * @param source the cloud source (for the column's low slab)
     * @param groundY the ground under the rectangle, as for {@link CloudSource#layers}
     * @param driftX, driftZ the layer's accumulated drift in blocks (world = cloud space + drift)
     * @param tick the interpolated tick
     * @param out receives the instances
     */
    public void collect(CloudSource source, double groundY, double x0, double z0, double x1, double z1,
                        double driftX, double driftZ, double tick, List<CumulusInstance> out) {
        if (!(Double.isFinite(x0) && Double.isFinite(z0) && Double.isFinite(x1) && Double.isFinite(z1)
                && Double.isFinite(driftX) && Double.isFinite(driftZ) && Double.isFinite(tick))) {
            return;
        }
        if (!(x1 > x0 && z1 > z0) || x1 - x0 > MAX_SPAN || z1 - z0 > MAX_SPAN) {
            return;
        }
        long gx0 = (long) Math.floor(x0 / CELL) - 1;
        long gx1 = (long) Math.floor(x1 / CELL) + 1;
        long gz0 = (long) Math.floor(z0 / CELL) - 1;
        long gz1 = (long) Math.floor(z1 / CELL) + 1;
        LayerStack column = new LayerStack();
        for (long gz = gz0; gz <= gz1; gz++) {
            for (long gx = gx0; gx <= gx1; gx++) {
                long key = AtmosMath.mixId(seed, S_CELL, gx, gz);
                double cx = gx * CELL + CELL * (CENTRE_MIN + CENTRE_SPAN * AtmosMath.unit(key, S_JX, 0, 0));
                double cz = gz * CELL + CELL * (CENTRE_MIN + CENTRE_SPAN * AtmosMath.unit(key, S_JZ, 0, 0));
                if (cx < x0 || cx >= x1 || cz < z0 || cz >= z1) {
                    continue;
                }
                double wx = cx + driftX;
                double wz = cz + driftZ;
                source.layers(wx, wz, groundY, column);
                if (column.lowType != LayerStack.CUMULUS || !(column.lowCover > 0)) {
                    continue;
                }
                double depthCap = column.lowTopY - column.lowBaseY;
                double depth = Math.min(DEPTH_MIN + (DEPTH_MAX - DEPTH_MIN) * AtmosMath.unit(key, S_DEPTH, 0, 0), depthCap);
                if (!(depth > 0)) {
                    continue;
                }
                double life = lifeTicks(key);
                double phase = AtmosMath.unit(key, S_PHASE, 0, 0) * life;
                double u = (tick + phase) / life;
                long k = (long) Math.floor(u);
                double f = u - k;
                double w = LIFE_BLEND_TICKS / life;
                double s = smoothstep01(clamp01((f - (1.0 - w)) / w));
                double x = birthChance(column.lowCover) * clusterAt(cx, cz);
                double g = (1.0 - s) * growth(AtmosMath.unit(key, S_HIT, k, 0), x)
                        + s * growth(AtmosMath.unit(key, S_HIT, k + 1, 0), x);
                if (!(g > 0)) {
                    continue;
                }
                double radius = RADIUS_MIN + (RADIUS_MAX - RADIUS_MIN) * AtmosMath.unit(key, S_RADIUS, 0, 0);
                out.add(new CumulusInstance(key, wx, wz, radius, Math.min(depth, radius * 1.42), column.lowBaseY, g, f));
            }
        }
    }

    /** The growth smoothstep of one threshold draw: {@code smoothstep(h, h + 0.08, x)}. */
    public static double growth(double h, double x) {
        return smoothstep01(clamp01((x - h) / GROWTH_WIDTH));
    }

    private double node(int k) {
        if (Double.isNaN(nodes[k])) {
            nodes[k] = solve(k / (double) COVER_NODES);
        }
        return nodes[k];
    }

    /** The smallest birth chance whose expected cover reaches {@code target}, by bisection. */
    private double solve(double target) {
        if (!(target > 0)) {
            return 0.0;
        }
        buildPatch();
        if (target >= expectedCover(P_SATURATED)) {
            return P_SATURATED;
        }
        double lo = 0.0;
        double hi = P_SATURATED;
        for (int i = 0; i < 40; i++) {
            double mid = 0.5 * (lo + hi);
            if (expectedCover(mid) < target) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        return 0.5 * (lo + hi);
    }

    /** Collects, for every patch sample, the clusters of the cells whose disks cover it. */
    private void buildPatch() {
        if (patchOffset != null) {
            return;
        }
        double half = PATCH / 2.0;
        int n = (int) Math.round(PATCH / PATCH_STEP);
        long g0 = (long) Math.floor((-half - RADIUS_MAX) / CELL);
        long g1 = (long) Math.floor((half + RADIUS_MAX) / CELL);
        int cellCount = (int) ((g1 - g0 + 1) * (g1 - g0 + 1));
        double[] cxs = new double[cellCount];
        double[] czs = new double[cellCount];
        double[] rs = new double[cellCount];
        double[] cs = new double[cellCount];
        double[] ws = new double[cellCount];
        int m = 0;
        for (long gz = g0; gz <= g1; gz++) {
            for (long gx = g0; gx <= g1; gx++) {
                long key = AtmosMath.mixId(seed, S_CELL, gx, gz);
                cxs[m] = gx * CELL + CELL * (CENTRE_MIN + CENTRE_SPAN * AtmosMath.unit(key, S_JX, 0, 0));
                czs[m] = gz * CELL + CELL * (CENTRE_MIN + CENTRE_SPAN * AtmosMath.unit(key, S_JZ, 0, 0));
                rs[m] = RADIUS_MIN + (RADIUS_MAX - RADIUS_MIN) * AtmosMath.unit(key, S_RADIUS, 0, 0);
                cs[m] = worldClusters[(int) (AtmosMath.unit(key, S_RANK, 0, 0) * worldClusters.length)];
                ws[m] = LIFE_BLEND_TICKS / lifeTicks(key);
                m++;
            }
        }
        int samples = n * n;
        int[] offset = new int[samples + 1];
        double[] cluster = new double[Math.max(16, samples * 4)];
        double[] blend = new double[cluster.length];
        int used = 0;
        int sample = 0;
        for (int j = 0; j < n; j++) {
            double z = -half + (j + 0.5) * PATCH_STEP;
            for (int i = 0; i < n; i++) {
                double x = -half + (i + 0.5) * PATCH_STEP;
                offset[sample] = used;
                for (int c = 0; c < m; c++) {
                    double dx = cxs[c] - x;
                    double dz = czs[c] - z;
                    if (dx * dx + dz * dz < rs[c] * rs[c]) {
                        if (used == cluster.length) {
                            cluster = Arrays.copyOf(cluster, cluster.length * 2);
                            blend = Arrays.copyOf(blend, blend.length * 2);
                        }
                        cluster[used] = cs[c];
                        blend[used] = ws[c];
                        used++;
                    }
                }
                sample++;
            }
        }
        offset[samples] = used;
        patchCluster = Arrays.copyOf(cluster, used);
        patchBlend = Arrays.copyOf(blend, used);
        patchOffset = offset;
    }

    /**
     * The sorted cluster values of a 48 km square, sampled every 120 blocks (400 by 400 points, about 1,200 independent
     * 1.4 km cells): the world's cluster distribution, used as the quantile function of the cover solve.
     */
    private static double[] worldClusterQuantiles(CumulusField field) {
        int side = 400;
        double[] values = new double[side * side];
        int n = 0;
        for (int j = 0; j < side; j++) {
            for (int i = 0; i < side; i++) {
                values[n++] = field.clusterAt(-24000 + i * 120.0, -24000 + j * 120.0);
            }
        }
        Arrays.sort(values);
        return values;
    }

    /** The hashed life of one cell, in ticks: 10 to 20 minutes. */
    private static double lifeTicks(long key) {
        return LIFE_MIN_TICKS + (LIFE_MAX_TICKS - LIFE_MIN_TICKS) * AtmosMath.unit(key, S_LIFE, 0, 0);
    }

    private static double clamp01(double v) {
        return v <= 0 ? 0 : (v >= 1 ? 1 : v);
    }

    /** The cubic GLSL smoothstep of a value already in [0, 1]. */
    private static double smoothstep01(double t) {
        return t * t * (3.0 - 2.0 * t);
    }

    /** The quintic fade of the value noise (the same curve as {@code Noise.smooth}). */
    private static double quintic(double t) {
        return t * t * t * (t * (t * 6 - 15) + 10);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }
}
