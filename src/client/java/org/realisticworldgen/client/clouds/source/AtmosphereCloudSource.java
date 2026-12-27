package org.realisticworldgen.client.clouds.source;

import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.planet.atmosphere.AtmosMath;
import org.realisticworldgen.planet.atmosphere.CellView;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleUnaryOperator;

public final class AtmosphereCloudSource implements CloudSource {

    /** What the source needs from the live atmosphere (implemented by {@code AtmosphereCloudFeed} over {@code AtmosphereView}). */
    public interface Feed {
        /** True once the view holds a frame pair for this dimension (also while extrapolating or stale). */
        boolean ready();

        /** The atmosphere's source id mixed with the dimension and the level: changes on a re-spin, a world or a dimension change. */
        long sourceId();

        /** Stable across clients observing the same atmosphere. */
        default long geometrySeed() { return sourceId(); }

        /** The weather tick of the current render frame, with partial ticks. */
        double tick();

        /**
         * Fills {@code out} with the live sample at (x, y, z) at {@link #tick()}, with the caller's ground height (NaN: the
         * frame's mean surface). Returns false when there is none.
         */
        boolean sample(double x, double y, double z, double groundY, WeatherSample out);

        /**
         * The far window at (x, z) in {@code out[0..5]}: {@code cloudLow, cloudHigh, cloudMid} (0 to 1), {@code precip}
         * (mm per tick), {@code lcl} (blocks above the mean surface) and {@code hMeanY} (absolute Y). False when no far
         * window is held.
         */
        boolean farAt(double x, double z, double[] out);

        /** Health already included in near samples, but absent from the raw far window. */
        default double farHealth() { return 1; }

        /** Adds candidates at {@link #tick()}. The source applies the radius in camera-local coordinates. */
        void cells(double x, double z, double radius, List<CellView> out);

        /** The steering wind at (x, z) in m/s, east and south, into {@code outXZ[0..1]}. */
        void steering(double x, double z, double[] outXZ);

        /**
         * The cloud space's drift at {@link #tick()}, in blocks (world = cloud space + drift): the steering wind integrated
         * at the camera. The slew lattice rides on it, so a front that the wind carries is not held back by the slew.
         */
        double driftX();

        /** The cloud space's drift in blocks (see {@link #driftX()}). */
        double driftZ();

        /**
         * The planet's wrap period in blocks into {@code out[0..1]} (x, z); false when the map does not wrap (the static
         * cloud-space texture then has no period). Default: a map that does not wrap.
         */
        default boolean wrapSides(double[] out) {
            return false;
        }

        /** A stable identity while the near window is unchanged. Null means its extent needs checking on each read. */
        default Object nearWindowIdentity() {
            return null;
        }

        /** The near window's outer cell edges {@code x0, z0, x1, z1} and the grid cell width into {@code out[0..4]}; false when none is held. */
        boolean nearExtent(double[] out);
    }

    /** The signature the top 16 bits of every atmosphere source id carry; the legacy ids never do. */
    public static final long ID_SIGNATURE = 0xA7A0_0000_0000_0000L;
    private static final long ID_MASK = 0x0000_FFFF_FFFF_FFFFL;
    /** Cells farther than this are not asked for (the packet carries cells within 26 km). */
    public static final double CELL_RADIUS = 26_000;
    /** Largest steering wind, m/s (the atmosphere's own cap). */
    public static final double MAX_WIND_MS = 45;
    /** Blocks of air per m/s of drift: the steering wind is m/s divided by 20 (ATMOSPHERE-DESIGN 4.4). */
    public static final double MPS_PER_BLOCK_TICK = 20.0;
    /**
     * The largest change of the birth chance {@code P} per tick that the cumulus field sees. 7e-5 keeps the largest per-puff
     * growth step between two rebuilds 40 ticks apart under 0.1 ({@code AtmosphereCloudPopTests}).
     */
    public static final double CHANCE_SLEW_PER_TICK = 7e-5;
    /** A lattice fraction closer than this to 0 or 1 is that node exactly (the tile capture asks on the lattice). */
    private static final double SNAP = 1e-9;
    /** Spacing of the slew lattice in blocks. */
    public static final double LATTICE = 64;
    /** A slew node not met for this many ticks (or met by a clock gone back) starts again at its raw value. */
    public static final long NODE_RESET_TICKS = 2_400;
    /** Far slabs (design 6): the low top above the base, the mid slab offsets, the cirrus offsets, from the mean surface. */
    public static final double FAR_LOW_TOP_BASE = 10, FAR_LOW_TOP_PER_COVER = 50;
    public static final double FAR_MID_BASE = 120, FAR_MID_TOP = 160, FAR_HIGH_BASE = 400, FAR_HIGH_TOP = 430;
    /** Far cover at or above which the far low slab is a deck rather than puffs. */
    public static final double FAR_DECK_COVER = 0.6;

    private final Feed feed;
    private final DoubleUnaryOperator chance, coverOf;
    private double slewPerTick = CHANCE_SLEW_PER_TICK;
    // CL-9: both samples ask the sampler for the covers WITHOUT its renewing texture (the flag is an input; the server never sets it).
    private final WeatherSample sample = textureless();
    private final WeatherSample nodeSample = textureless();
    private final double[] wrapBuf = new double[2];
    private boolean cacheWrapped;
    private final double[] far = new double[6];
    private final double[] ext = new double[5];
    private final LayerStack nearStack = new LayerStack();
    private final LayerStack farStack = new LayerStack();
    private final double[] cellPeriod = new double[2];
    private final List<CellView> cellBuf = new ArrayList<>();
    private final Map<Long, Node> nodes = new HashMap<>();
    private long samples, farReads, nodesFor = Long.MIN_VALUE;
    /** A replacement window can arrive without the weather clock advancing. */
    private Object cacheWindow;
    private double cacheTick = Double.NaN, cacheDx, cacheDz;
    private long cacheId, cacheSeed;
    private boolean cacheHaveNear;
    private double lastPrune = Double.NEGATIVE_INFINITY, driftNowX, driftNowZ, queryX, queryZ, queryCover;
    private long clamped;

    private static final class Node {
        /** The slewed birth chance, the cover that has it, and the tick it was advanced to. */
        double value, cover, tick;
    }

    /** A source whose slew uses the reference cumulus birth chance ({@link CumulusDrive}). */
    public AtmosphereCloudSource(Feed feed) {
        this(feed, CumulusDrive::chance, CumulusDrive::cover);
    }

    /**
     * {@code chance} maps a cover 0 to 1 to the cumulus birth chance (nondecreasing); the slew runs in that space.
     * {@code coverOf} is its inverse: the smallest cover with at least that chance.
     */
    public AtmosphereCloudSource(Feed feed, DoubleUnaryOperator chance, DoubleUnaryOperator coverOf) {
        if (feed == null || chance == null || coverOf == null) {
            throw new IllegalArgumentException("atmosphere cloud feed is required");
        }
        this.feed = feed;
        this.chance = chance;
        this.coverOf = coverOf;
    }

    /**
     * Overrides the slew limit (blocks of {@code P} per tick). Only the pictures that show the source without its slew use
     * it; the game never calls it.
     */
    public void slewPerTick(double limit) {
        this.slewPerTick = limit;
    }

    /** Sampler calls this source made (near columns and slew nodes), for the cost report. */
    public long sampleCalls() {
        return samples;
    }

    /** Far-window reads this source made. */
    public long farReads() {
        return farReads;
    }

    /** Inputs this source had to clamp. Zero on a healthy atmosphere. */
    public long clampedInputs() {
        return clamped;
    }

    /** Live slew nodes, for tests. */
    public int slewNodes() {
        return nodes.size();
    }

    @Override
    public long sourceId() {
        return tagged(feed.sourceId());
    }

    @Override
    public long geometrySeed() {
        return tagged(feed.geometrySeed());
    }

    private static long tagged(long h) {
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 29;
        return ID_SIGNATURE | (h & ID_MASK);
    }

    @Override
    public double tick() {
        double t = feed.tick();
        if (!Double.isFinite(t)) {
            clamped++;
            return 0;
        }
        return t;
    }

    @Override
    public boolean ready() {
        return feed.ready();
    }

    @Override
    public boolean live() {
        return true;
    }

    @Override
    public Object windowIdentity() {
        return feed.nearWindowIdentity();
    }

    private static WeatherSample textureless() {
        WeatherSample s = new WeatherSample();
        s.textureless = true;
        return s;
    }

    /**
     * CL-9: the cover multiplier of the static cloud-space texture at the world point (x, z): the sampler's two-octave lattice
     * keyed by the source id, read at {@code world - drift} so a cover the wind carries keeps its pattern, never renewed. 1 when
     * the drift or the id is not known yet (the sky is not live).
     */
    private double staticMul(double x, double z) {
        double dx = cacheDx, dz = cacheDz;
        if (!Double.isFinite(dx) || !Double.isFinite(dz) || !Double.isFinite(x) || !Double.isFinite(z)) {
            return 1;
        }
        return WeatherSampler.staticTextureMultiplier(cacheSeed, x - dx, z - dz, cacheWrapped ? wrapBuf[0] : 0,
                cacheWrapped ? wrapBuf[1] : 0);
    }

    /** A cover in [0, 1] times the static texture at (x, z), clamped to [0, 1]. */
    private double textured(double cover, double x, double z) {
        return cover > 0 ? Math.min(1, cover * staticMul(x, z)) : 0;
    }

    @Override
    public boolean wrapSides(double[] out) {
        refresh();
        if (!cacheWrapped) {
            return false;
        }
        out[0] = wrapBuf[0];
        out[1] = wrapBuf[1];
        return true;
    }

    /** Read drift and geometry once per weather tick or new window. */
    private void refresh() {
        double t = feed.tick();
        Object window = feed.nearWindowIdentity();
        if (t != cacheTick || window != cacheWindow) {
            cacheTick = t;
            cacheWindow = window;
            cacheDx = feed.driftX();
            cacheDz = feed.driftZ();
            cacheId = feed.sourceId();
            cacheSeed = feed.geometrySeed();
            cacheHaveNear = feed.nearExtent(ext);
            cacheWrapped = feed.wrapSides(wrapBuf);
        } else if (window == null) {
            cacheHaveNear = feed.nearExtent(ext);
        }
    }

    @Override
    public void layers(double x, double z, double groundY, LayerStack out) {
        readColumn(x, z, groundY, out, false);
    }

    @Override
    public float layersAndRain(double x, double z, double groundY, LayerStack out) {
        // Rain always uses y=63 with unknown ground. Even a known height of 63 changes the surface input.
        if (!Double.isNaN(groundY)) return CloudSource.super.layersAndRain(x, z, groundY, out);
        return readColumn(x, z, groundY, out, true);
    }

    private float readColumn(double x, double z, double groundY, LayerStack out, boolean includeRain) {
        out.clear(groundY);
        if (!feed.ready() || !Double.isFinite(x) || !Double.isFinite(z)) {
            return 0;
        }
        double t = sampleWindow(x, z);
        boolean sampled = t > 0 && fillNear(x, z, groundY, nearStack);
        if (t < 1) {
            fillFar(groundY, farStack);
        }
        if (t >= 1) {
            copy(nearStack, out);
        } else if (t <= 0) {
            copy(farStack, out);
        } else {
            blend(nearStack, farStack, t, out);
        }
        // The far window already includes both phases in its combined rate.
        out.snowing = sampled && t * unit(sample.snowIntensity) >= LayerStack.BANK_INTENSITY;
        if (!includeRain) return 0;
        // Slew nodes use nodeSample, leaving the original column intact. Never reuse a failed read.
        if (t > 0 && !sampled) return rainIntensity(x, z);
        return rain(t, sampled ? t * unit(sample.rainIntensity) : 0);
    }

    /** Fetches the far column only in the overlap or beyond it. Without it, both clouds and rain use the near sample. */
    private double sampleWindow(double x, double z) {
        refresh();
        double t = cacheHaveNear ? nearWeight(x, z) : 1;
        if (t < 1) {
            farReads++;
            if (!feed.farAt(x, z, far)) return 1;
        }
        return t;
    }

    /** Blend over two cells, finishing at the last sample centre where bilinear support ends. */
    private double nearWeight(double x, double z) {
        double cw = ext[4];
        double d = Math.min(Math.min(x - ext[0], ext[2] - x), Math.min(z - ext[1], ext[3] - z)) - 0.5 * cw;
        if (!(d > 0) || !(cw > 0)) {
            return 0;
        }
        double u = Math.min(1, d / (2 * cw));
        return u * u * (3 - 2 * u);
    }

    private boolean fillNear(double x, double z, double groundY, LayerStack out) {
        out.clear(groundY);
        samples++;
        WeatherSample s = sample;
        if (!feed.sample(x, finiteOr(groundY, 63), z, groundY, s)) {
            return false;
        }
        double low = textured(unit(s.cloudLow), x, z);
        double mid = textured(unit(s.cloudMid), x, z);
        double high = textured(unit(s.cloudHigh), x, z);
        double fog = unit(s.fogDensity);
        if (s.lowType == LayerStack.FOG && fog > 0) {
            out.lowType = LayerStack.FOG;
            out.lowBaseY = (float) finiteOr(groundY, s.lowBaseY);
            out.lowTopY = (float) Math.max(out.lowBaseY, s.fogTopY);
            out.lowCover = (float) fog;
        } else if (low > 0) {
            byte type = s.lowType == LayerStack.NONE || s.lowType == LayerStack.FOG ? LayerStack.CUMULUS : s.lowType;
            out.lowType = type;
            out.lowBaseY = s.lowBaseY;
            out.lowTopY = Math.max(s.lowTopY, s.lowBaseY);
            out.lowCover = (float) (type == LayerStack.CUMULUS ? slewed(x, z, groundY, low) : low);
        }
        if (mid > 0) {
            out.midBaseY = s.midBaseY;
            out.midTopY = Math.max(s.midTopY, s.midBaseY);
            out.midCover = (float) mid;
        }
        if (high > 0) {
            out.highBaseY = s.highBaseY;
            out.highTopY = Math.max(s.highTopY, s.highBaseY);
            out.highCover = (float) high;
        }
        if (fog > 0) {
            out.fogTopY = Math.max(out.fogTopY, s.fogTopY);
        }
        out.nimbostratus = out.midCover > 0 && Math.abs(out.midBaseY - out.lowBaseY) < 1;
        return true;
    }

    /** The far slabs of design 6 from {@link #far}: low from {@code hMeanY + CloudGeometry.baseDepth(lcl)} (at least CLEARANCE over the ground), mid 120 to 160 above it, cirrus at 400 to 430. */
    private void fillFar(double groundY, LayerStack out) {
        out.clear(groundY);
        double health = unit(feed.farHealth());
        double low = unit(far[0]);
        double high = unit(far[1]);
        double mid = unit(far[2]);
        double lcl = Math.max(0, finiteOr(far[4], 0));
        double hMean = finiteOr(far[5], finiteOr(groundY, CloudGeometry.SEA_Y));
        // Beyond loaded chunks the heightmap returns NaN. Use the packet's mean terrain for clearance there.
        double base = Math.max(hMean + CloudGeometry.baseDepth(lcl), finiteOr(groundY, hMean) + CloudGeometry.CLEARANCE);
        if (low > 0) {
            out.lowType = low >= FAR_DECK_COVER ? LayerStack.STRATOCUMULUS : LayerStack.CUMULUS;
            out.lowBaseY = (float) base;
            out.lowTopY = (float) (base + FAR_LOW_TOP_BASE + FAR_LOW_TOP_PER_COVER * low);
            out.lowCover = (float) low * (float) health;
        }
        if (mid > 0) {
            out.midBaseY = (float) (base + FAR_MID_BASE);
            out.midTopY = (float) (base + FAR_MID_TOP);
            out.midCover = (float) mid * (float) health;
        }
        if (high > 0) {
            out.highBaseY = (float) (hMean + FAR_HIGH_BASE);
            out.highTopY = (float) (hMean + FAR_HIGH_TOP);
            out.highCover = (float) high * (float) health;
        }
    }

    private static void copy(LayerStack a, LayerStack out) {
        out.lowType = a.lowType;
        out.lowBaseY = a.lowBaseY;
        out.lowTopY = a.lowTopY;
        out.lowCover = a.lowCover;
        out.midBaseY = a.midBaseY;
        out.midTopY = a.midTopY;
        out.midCover = a.midCover;
        out.highBaseY = a.highBaseY;
        out.highTopY = a.highTopY;
        out.highCover = a.highCover;
        out.fogTopY = a.fogTopY;
        out.nimbostratus = a.nimbostratus;
    }

    /** Near weight {@code t} against far weight {@code 1 - t}: covers blend, a slab missing on one side takes the other's heights. */
    private static void blend(LayerStack near, LayerStack far, double t, LayerStack out) {
        out.lowCover = (float) (t * near.lowCover + (1 - t) * far.lowCover);
        if (near.lowCover > 0 && far.lowCover > 0) {
            out.lowBaseY = (float) (t * near.lowBaseY + (1 - t) * far.lowBaseY);
            out.lowTopY = (float) (t * near.lowTopY + (1 - t) * far.lowTopY);
            out.lowType = t >= 0.5 ? near.lowType : far.lowType;
        } else if (near.lowCover > 0) {
            out.lowBaseY = near.lowBaseY;
            out.lowTopY = near.lowTopY;
            out.lowType = near.lowType;
        } else if (far.lowCover > 0) {
            out.lowBaseY = far.lowBaseY;
            out.lowTopY = far.lowTopY;
            out.lowType = far.lowType;
        }
        out.midCover = (float) (t * near.midCover + (1 - t) * far.midCover);
        if (near.midCover > 0 && far.midCover > 0) {
            out.midBaseY = (float) (t * near.midBaseY + (1 - t) * far.midBaseY);
            out.midTopY = (float) (t * near.midTopY + (1 - t) * far.midTopY);
        } else if (near.midCover > 0) {
            out.midBaseY = near.midBaseY;
            out.midTopY = near.midTopY;
        } else if (far.midCover > 0) {
            out.midBaseY = far.midBaseY;
            out.midTopY = far.midTopY;
        }
        out.highCover = (float) (t * near.highCover + (1 - t) * far.highCover);
        if (near.highCover > 0 && far.highCover > 0) {
            out.highBaseY = (float) (t * near.highBaseY + (1 - t) * far.highBaseY);
            out.highTopY = (float) (t * near.highTopY + (1 - t) * far.highTopY);
        } else if (near.highCover > 0) {
            out.highBaseY = near.highBaseY;
            out.highTopY = near.highTopY;
        } else if (far.highCover > 0) {
            out.highBaseY = far.highBaseY;
            out.highTopY = far.highTopY;
        }
        out.fogTopY = near.fogTopY;
        out.nimbostratus = t >= 0.5 && near.nimbostratus;
    }

    // ---- the cover slew ----

    /**
     * The slewed cumulus cover at (x, z): the bilinear blend of the four lattice nodes around it, each advanced to the
     * current tick. {@code raw} is the unslewed cover at (x, z) that the caller already sampled: it is also the target of the
     * node standing exactly there (the tile capture asks on the lattice itself, so it costs one node and no second sample),
     * and the answer when the clock or the drift is not finite.
     */
    private double slewed(double x, double z, double groundY, double raw) {
        double now = cacheTick;
        double dx = cacheDx, dz = cacheDz;
        if (!Double.isFinite(now) || !Double.isFinite(dx) || !Double.isFinite(dz)) {
            return raw;
        }
        long id = cacheId;
        if (id != nodesFor) {
            // A re-spin, a new world or a flip: nodes of the old sky mean nothing here.
            nodes.clear();
            nodesFor = id;
        }
        prune(now);
        driftNowX = dx;
        driftNowZ = dz;
        queryX = x;
        queryZ = z;
        queryCover = raw;
        double gx = (x - dx) / LATTICE, gz = (z - dz) / LATTICE;
        long ix = (long) Math.floor(gx), iz = (long) Math.floor(gz);
        double fx = gx - ix, fz = gz - iz;
        if (fx < SNAP) {
            fx = 0;
        } else if (fx > 1 - SNAP) {
            ix++;
            fx = 0;
        }
        if (fz < SNAP) {
            fz = 0;
        } else if (fz > 1 - SNAP) {
            iz++;
            fz = 0;
        }
        Node n00 = node(ix, iz, groundY, now);
        if (fx == 0 && fz == 0) {
            return n00.cover;
        }
        double v00 = n00.value;
        double v10 = fx > 0 ? node(ix + 1, iz, groundY, now).value : 0;
        double v01 = fz > 0 ? node(ix, iz + 1, groundY, now).value : 0;
        double v11 = fx > 0 && fz > 0 ? node(ix + 1, iz + 1, groundY, now).value : 0;
        double p = (1 - fz) * ((1 - fx) * v00 + fx * v10) + fz * ((1 - fx) * v01 + fx * v11);
        return coverOf.applyAsDouble(p);
    }

    private Node node(long ix, long iz, double groundY, double now) {
        long key = (ix << 32) ^ (iz & 0xFFFF_FFFFL);
        Node n = nodes.get(key);
        if (n != null && n.tick == now) {
            return n;
        }
        double nx = ix * LATTICE + driftNowX, nz = iz * LATTICE + driftNowZ;
        double rawCover;
        if (Math.abs(nx - queryX) < 1e-6 && Math.abs(nz - queryZ) < 1e-6) {
            rawCover = queryCover;
        } else {
            samples++;
            rawCover = feed.sample(nx, finiteOr(groundY, 63), nz, groundY, nodeSample)
                    ? textured(unit(nodeSample.cloudLow), nx, nz) : 0;
        }
        double target = chance.applyAsDouble(rawCover);
        if (n == null) {
            n = new Node();
            n.value = target;
            n.cover = rawCover;
            nodes.put(key, n);
        } else if (now < n.tick || now - n.tick > NODE_RESET_TICKS) {
            n.value = target;
            n.cover = rawCover;
        } else {
            double step = slewPerTick * (now - n.tick);
            double delta = target - n.value;
            if (Math.abs(delta) <= step) {
                n.value = target;
                n.cover = rawCover;
            } else {
                n.value += delta > 0 ? step : -step;
                n.cover = coverOf.applyAsDouble(n.value);
            }
        }
        n.tick = now;
        return n;
    }

    private void prune(double now) {
        if (now - lastPrune < 600 && now >= lastPrune) {
            return;
        }
        lastPrune = now;
        for (Iterator<Node> it = nodes.values().iterator(); it.hasNext(); ) {
            Node n = it.next();
            if (now < n.tick || now - n.tick > NODE_RESET_TICKS) {
                it.remove();
            }
        }
    }

    // ---- cells, wind, rain ----

    @Override
    public void cells(double x, double z, double radius, List<CloudCell> out) {
        if (!feed.ready() || !(radius >= 0)) {
            return;
        }
        cellBuf.clear();
        double range = Math.min(radius, CELL_RADIUS);
        feed.cells(x, z, range, cellBuf);
        if (cellBuf.isEmpty()) return;
        boolean wrapped = feed.wrapSides(cellPeriod) && cellPeriod[0] > 0 && cellPeriod[1] > 0
                && Double.isFinite(cellPeriod[0]) && Double.isFinite(cellPeriod[1]);
        for (CellView c : cellBuf) {
            // Match WeatherSampler's minimum image. Keep it for the meshes and the march, too:
            // the canonical position can jump a whole planet width while a storm passes overhead.
            double cx = c.x, cz = c.z;
            if (wrapped) {
                cx -= cellPeriod[0] * Math.rint((cx - x) / cellPeriod[0]);
                cz -= cellPeriod[1] * Math.rint((cz - z) / cellPeriod[1]);
            }
            double dx = cx - x, dz = cz - z;
            if (!(dx * dx + dz * dz <= range * range)) continue;
            // The ring fields and the hail diameter are not part of CloudCell and are dropped here.
            out.add(new CloudCell(c.id, c.kind, c.stage, cx, cz, c.vx, c.vz, c.r, c.a, c.w, c.coreRate, c.flashPerMin,
                    c.baseY, c.topY, c.elY, c.anvilBaseY, c.anvilTopY, c.anvilRadius, c.anvilDirX, c.anvilDirZ));
        }
    }

    @Override
    public void steeringWind(double x, double z, int layerGroup, double[] outXZ) {
        outXZ[0] = 0;
        outXZ[1] = 0;
        if (!feed.ready()) {
            return;
        }
        feed.steering(x, z, outXZ);
        double wx = finiteOr(outXZ[0], 0), wz = finiteOr(outXZ[1], 0);
        double speed = Math.hypot(wx, wz);
        if (speed > MAX_WIND_MS) {
            wx *= MAX_WIND_MS / speed;
            wz *= MAX_WIND_MS / speed;
        }
        outXZ[0] = wx / MPS_PER_BLOCK_TICK;
        outXZ[1] = wz / MPS_PER_BLOCK_TICK;
    }

    @Override
    public float rainIntensity(double x, double z) {
        if (!feed.ready() || !Double.isFinite(x) || !Double.isFinite(z)) {
            return 0f;
        }
        double t = sampleWindow(x, z);
        double rain = 0;
        if (t > 0) {
            samples++;
            if (feed.sample(x, 63, z, Double.NaN, nodeSample)) {
                rain += t * unit(nodeSample.rainIntensity);
            }
        }
        return rain(t, rain);
    }

    private float rain(double t, double rain) {
        if (t < 1) {
            // Scale intensity after the nonlinear conversion, just as for a near WeatherSample.
            rain += (1 - t) * unit(feed.farHealth()) * (1 - Math.exp(-Math.max(0, finiteOr(far[3], 0)) / CloudGeometry.P0));
        }
        return (float) unit(rain);
    }

    // ---- numerics ----

    /** A value in [0, 1]; NaN becomes 0. Each change is counted. */
    private double unit(double v) {
        if (Double.isNaN(v)) {
            clamped++;
            return 0;
        }
        if (v < 0 || v > 1) {
            clamped++;
            return AtmosMath.clamp(v, 0, 1);
        }
        return v;
    }

    private static double finiteOr(double v, double fallback) {
        return Double.isFinite(v) ? v : fallback;
    }
}
