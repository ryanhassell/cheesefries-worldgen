package org.realisticworldgen.client.clouds.style.c;

import org.realisticworldgen.client.clouds.CumulusInstance;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * CR17 amendment of CR16's cumulus packing: the <b>cloud record grid</b> that {@code rwg_cloud_march.fsh} reads as
 * {@code CloudRecords}. CR16's {@link SoftFieldPack} instance texture (140 × 140, four channels) cannot carry a cloud's
 * identity, so a cloud that drifted into the neighbouring texel took a new shape (a visible pop). A record carries the
 * cloud's stable 64-bit seed ({@link CumulusInstance#id()} in the game) and the puff set built from it, so the shape is
 * the same in whichever cell the cloud sits.
 *
 * <h2>Layout</h2>
 * One RGBA32F texture, {@code side · TEXELS} wide and {@code side} tall. Cell {@code (ix, iz)} of the grid is texels
 * {@code ix · TEXELS + t} of row {@code iz}, {@code t} from 0 to {@link #TEXELS} − 1:
 * <pre>
 *  t 0   (cx − originX, cz − originZ, radius, height)   radius 0 marks an empty cell
 *  t 1   (base Y, layer top Y, bound, puff count)        bound: horizontal reach of the puffs from the centre; in the
 *                                                        game's records (CR18) the layer top slot holds the voxel tier
 *                                                        (StyleCTiers.recordValue: 60,000 plus its code)
 *  t 2   (seed bits 0-15, 16-31, 32-47, 48-63)           each chunk exact in a float (SoftNoise64.chunks16)
 *  t 3+j (px, pz, pr, top) of puff j + 1, j 0 to 8       puff 0 is implicit: (0, 0, 0.66 radius, 0.80 height)
 * </pre>
 * The centre is stored relative to the grid origin, so it keeps float precision far from the world origin. The grid's
 * origin, cell size and side are uniforms ({@code CloudMarchField.RecordGrid}), so the game's grid
 * ({@link org.realisticworldgen.client.clouds.CumulusField#CELL}, 140 cells) and the style C reference's own grid
 * (230 blocks, 227 cells) use the same shader.
 *
 * <p>The puff set is the reference's {@code SoftCloudField.Cumulus} constructor, exactly: a main body, two turrets and
 * three to seven side bubbles, each from {@link SoftNoise64#unit} of the seed. A puff's centre height and half height
 * follow from its top and its lift (0.30 for the body, 0.55 for the turrets, 0.28 for the side bubbles), as
 * {@link #LIFT}.
 *
 * <p>Pure: {@code java.*} and the cloud scene's records only. Nothing throws on a numeric range: bad values are dropped
 * or clamped and counted ({@link #clampedInputs()}).
 */
public final class SoftCloudRecords {
    /** Texels per record. */
    public static final int TEXELS = 12;
    /** Texel offsets inside a record. */
    public static final int T_HEAD = 0;
    public static final int T_LAYER = 1;
    public static final int T_SEED = 2;
    public static final int T_PUFF = 3;
    /** Puffs per cloud at most: the body, two turrets and up to seven side bubbles. */
    public static final int MAX_PUFFS = 10;
    /** The game's grid side (cells), as CR16's instance window. */
    public static final int GAME_SIDE = SoftFieldPack.INSTANCE_SIDE;
    /** Largest grid side this layout allows (the texture is side · TEXELS wide; 16,384 is a safe texture width). */
    public static final int MAX_SIDE = 16384 / TEXELS;
    /** Lift of puff {@code j}: the share of its top that lies below its centre. */
    public static final double LIFT_BODY = 0.30;
    public static final double LIFT_TURRET = 0.55;
    public static final double LIFT_SIDE = 0.28;
    /** Radii and depths beyond this are clamped and counted. */
    public static final double SIZE_LIMIT = 100_000.0;
    /** A layer top for records with no layer limit (the reference's {@code layer.top + 2} gate is then never reached). */
    public static final double NO_LAYER_TOP = 60_000.0;

    private static final AtomicLong CLAMPED = new AtomicLong();

    private SoftCloudRecords() {}

    /** The lift of puff {@code j} (0 body, 1 and 2 turrets, 3 and up side bubbles). */
    public static double lift(int j) {
        return j == 0 ? LIFT_BODY : (j <= 2 ? LIFT_TURRET : LIFT_SIDE);
    }

    /** One grid of records and its placement. {@code data} is the texture, {@code side · TEXELS × side × 4} floats. */
    public static final class Grid {
        public final double originX, originZ, cell;
        public final int side;
        public final float[] data;

        Grid(double originX, double originZ, double cell, int side) {
            this.originX = originX;
            this.originZ = originZ;
            this.cell = cell;
            this.side = side;
            this.data = new float[side * TEXELS * side * 4];
        }

        /** Texture width in texels. */
        public int width() {
            return side * TEXELS;
        }

        /** The float index of channel {@code channel} of texel {@code t} of cell {@code (ix, iz)}; -1 outside (counted). */
        public int channel(int ix, int iz, int t, int channel) {
            if (ix < 0 || ix >= side || iz < 0 || iz >= side || t < 0 || t >= TEXELS || channel < 0 || channel > 3) {
                CLAMPED.incrementAndGet();
                return -1;
            }
            return ((iz * side + ix) * TEXELS + t) * 4 + channel;
        }

        /** The cell index along one axis that holds world coordinate {@code world}; -1 outside the grid (not counted). */
        public int cellOf(double origin, double world) {
            double t = Math.floor((world - origin) / cell);
            return t >= 0 && t < side ? (int) t : -1;
        }

        /** Whether cell {@code (ix, iz)} holds a cloud. */
        public boolean occupied(int ix, int iz) {
            int at = channel(ix, iz, T_HEAD, 2);
            return at >= 0 && data[at] > 0;
        }

        /** The seed of the cloud in cell {@code (ix, iz)}, from its four chunks (0 for an empty or outside cell). */
        public long seed(int ix, int iz) {
            int at = channel(ix, iz, T_SEED, 0);
            if (at < 0) {
                return 0;
            }
            return SoftNoise64.fromChunks16(data[at], data[at + 1], data[at + 2], data[at + 3]);
        }
    }

    /**
     * A new, empty grid. The side is clamped to [1, {@link #MAX_SIDE}] and a non-positive or non-finite cell to 1 block
     * (both counted); non-finite origins become 0 (counted).
     */
    public static Grid newGrid(double originX, double originZ, double cell, int side) {
        int s = side;
        if (s < 1 || s > MAX_SIDE) {
            s = Math.max(1, Math.min(MAX_SIDE, s));
            CLAMPED.incrementAndGet();
        }
        double c = cell;
        if (!(c > 0) || !Double.isFinite(c)) {
            c = 1;
            CLAMPED.incrementAndGet();
        }
        return new Grid(finiteOrZero(originX), finiteOrZero(originZ), c, s);
    }

    /**
     * Writes one cloud into cell {@code (ix, iz)}, replacing what was there: the head, the layer texel, the seed chunks
     * and the puff set built from the seed (the reference's {@code Cumulus} constructor). Returns false, writing nothing,
     * when the cell is outside the grid or a value is not finite or not positive (counted).
     */
    public static boolean write(Grid g, int ix, int iz, double cx, double cz, double radius, double height, double base,
                                double layerTop, long seed) {
        if (g.channel(ix, iz, 0, 0) < 0) {
            return false;
        }
        if (!(Double.isFinite(cx) && Double.isFinite(cz) && Double.isFinite(base) && radius > 0 && height > 0
                && Double.isFinite(radius) && Double.isFinite(height))) {
            CLAMPED.incrementAndGet();
            return false;
        }
        double r = Math.min(SIZE_LIMIT, radius);
        double h = Math.min(SIZE_LIMIT, height);
        double top = Double.isFinite(layerTop) ? Math.min(NO_LAYER_TOP, layerTop) : NO_LAYER_TOP;
        if (r != radius || h != height || top != layerTop && Double.isFinite(layerTop)) {
            CLAMPED.incrementAndGet();
        }
        double[] puffs = new double[MAX_PUFFS * 4 + 1];
        int n = puffs(seed, r, h, puffs);
        double bound = puffs[MAX_PUFFS * 4];
        int head = g.channel(ix, iz, T_HEAD, 0);
        Arrays.fill(g.data, head, head + TEXELS * 4, 0f);
        g.data[head] = (float) (cx - g.originX);
        g.data[head + 1] = (float) (cz - g.originZ);
        g.data[head + 2] = (float) r;
        g.data[head + 3] = (float) h;
        int layer = head + T_LAYER * 4;
        g.data[layer] = (float) base;
        g.data[layer + 1] = (float) top;
        g.data[layer + 2] = (float) bound;
        g.data[layer + 3] = n;
        float[] chunks = SoftNoise64.chunks16(seed);
        System.arraycopy(chunks, 0, g.data, head + T_SEED * 4, 4);
        for (int j = 1; j < n; j++) {
            int at = head + (T_PUFF + j - 1) * 4;
            g.data[at] = (float) puffs[j * 4];
            g.data[at + 1] = (float) puffs[j * 4 + 1];
            g.data[at + 2] = (float) puffs[j * 4 + 2];
            g.data[at + 3] = (float) puffs[j * 4 + 3];
        }
        return true;
    }

    /**
     * The reference's puff set for a cloud of {@code radius} and {@code height} with {@code seed}: writes
     * {@code (px, pz, pr, top)} of each puff into {@code out} (4 per puff), the reference's bound into
     * {@code out[MAX_PUFFS * 4]} (the farthest side-bubble reach, or the body radius, plus a tenth of the radius), and
     * returns the count (6 to 10). {@code out} holds at least {@code MAX_PUFFS * 4 + 1} values.
     */
    public static int puffs(long seed, double radius, double height, double[] out) {
        int sides = 3 + (int) Math.min(4, radius / 30);
        int n = 1 + 2 + sides;
        double far = 0;
        set(out, 0, 0, 0, 0.66 * radius, 0.80 * height);
        for (int j = 1; j <= 2; j++) {
            double a = SoftNoise64.unit(seed, j, 1) * Math.PI * 2;
            double d = (0.05 + 0.22 * SoftNoise64.unit(seed, j, 2)) * radius;
            double top = height * (j == 1 ? 1.0 : 0.86 + 0.08 * SoftNoise64.unit(seed, j, 5));
            set(out, j, Math.cos(a) * d, Math.sin(a) * d, (0.30 + 0.10 * SoftNoise64.unit(seed, j, 3)) * radius, top);
        }
        for (int j = 3; j < n; j++) {
            double a = (j - 3) * Math.PI * 2 / sides + SoftNoise64.unit(seed, j, 1) * 1.1;
            double d = (0.36 + 0.26 * SoftNoise64.unit(seed, j, 2)) * radius;
            double r = (0.30 + 0.16 * SoftNoise64.unit(seed, j, 3)) * radius;
            double top = (0.40 + 0.32 * SoftNoise64.unit(seed, j, 4)) * height * (1 - 0.30 * d / radius);
            set(out, j, Math.cos(a) * d, Math.sin(a) * d, r, top);
            far = Math.max(far, d + r);
        }
        out[MAX_PUFFS * 4] = Math.max(far, out[2]) + 0.1 * radius;
        return n;
    }

    private static void set(double[] out, int j, double px, double pz, double pr, double top) {
        out[j * 4] = px;
        out[j * 4 + 1] = pz;
        out[j * 4 + 2] = pr;
        out[j * 4 + 3] = top;
    }

    /**
     * Packs the game's cumulus instances into {@code g} (cleared first). Each cloud goes into the cell that holds its
     * current centre, with its {@link CumulusInstance#id()} as the seed, its growth folded into the radius (style C's
     * growth scales bubble radii, CLOUD-RENDERER.md 1.9) and no layer-top limit. A second cloud in one cell keeps the
     * larger radius and the other is counted as dropped, as CR16 did.
     *
     * @return the number of instances dropped (outside the grid, not finite, zero-sized, or lost to a larger neighbour)
     */
    public static int packInstances(List<CumulusInstance> instances, Grid g) {
        Arrays.fill(g.data, 0f);
        if (instances == null) {
            return 0;
        }
        int dropped = 0;
        for (CumulusInstance c : instances) {
            if (c == null || !(Double.isFinite(c.x()) && Double.isFinite(c.z()) && Double.isFinite(c.radius())
                    && Double.isFinite(c.depth()) && Double.isFinite(c.growth()) && Double.isFinite(c.baseY()))) {
                dropped++;
                CLAMPED.incrementAndGet();
                continue;
            }
            int ix = g.cellOf(g.originX, c.x());
            int iz = g.cellOf(g.originZ, c.z());
            double radius = Math.max(0, c.radius()) * Math.max(0, Math.min(1, c.growth()));
            if (ix < 0 || iz < 0 || !(radius > 0) || !(c.depth() > 0)) {
                dropped++;
                continue;
            }
            int head = g.channel(ix, iz, T_HEAD, 0);
            if (g.data[head + 2] > 0) {
                dropped++;
                if (g.data[head + 2] >= radius) {
                    continue;
                }
            }
            if (!write(g, ix, iz, c.x(), c.z(), radius, c.depth(), c.baseY(), NO_LAYER_TOP, c.id())) {
                dropped++;
            }
        }
        return dropped;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // CR18: the game path's extensions (all within the twelve-texel layout)
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Opacity steps of the per-object hand-over (CLOUD-RENDERER.md 1.9, style C "per-object tier hand-over by stepped
     * opacity"). A record is drawn at {@code 1 - hidden / 3}: 1, 2/3, 1/3, and a record with all three steps hidden is
     * not written at all. The steps ride in the fraction of the puff count ({@code t1.w = count + hidden / 4}): the
     * shader and the mirror read the count with a truncation, as before, so a record with no hidden step is exactly
     * CR17's record, and the reference parity grids (always whole counts) are unchanged.
     */
    public static final int FADE_STEPS = 3;
    /** {@code t0.w} of an <b>empty</b> cell: the march may skip the cell (see {@link #markSkips}). */
    public static final float SKIP_FLAG = 1f;
    /** {@code t0.w} of an empty cell whose 3 by 3 neighbourhood is empty: skippable for small voxels only. */
    public static final float SKIP_FLAG_NEAR = 0.5f;
    /** Cells around a skippable cell that must be empty too: two each way, so a voxel centre up to 64 blocks into a
     *  neighbouring cell still finds every record of its own 3 by 3 lookup empty. */
    public static final int SKIP_REACH = 2;

    /** The stored puff count with {@code hidden} opacity steps (0 to 2) folded into its fraction. */
    public static float encodeCount(int count, int hidden) {
        int h = Math.max(0, Math.min(FADE_STEPS - 1, hidden));
        return count + h * 0.25f;
    }

    /** The opacity factor a stored puff count carries: {@code 1 - 4/3 · fract(w)}, the shader's {@code record_fade}. */
    public static double fadeOf(double storedCount) {
        if (!Double.isFinite(storedCount)) {
            return 0;
        }
        double f = storedCount - Math.floor(storedCount);
        return Math.max(0, 1 - f * (4.0 / 3.0));
    }

    /** Hidden opacity steps (0 to 3) for a stepped visibility {@code 0..1}: thirds, rounded toward visible. */
    public static int hiddenSteps(double visibility) {
        if (!(visibility > 0)) {
            return FADE_STEPS;
        }
        int shown = (int) Math.ceil(Math.min(1, visibility) * FADE_STEPS - 1e-9);
        return FADE_STEPS - Math.max(1, Math.min(FADE_STEPS, shown));
    }

    /**
     * The game path's writer (CR18): the puff set is built at the cloud's <b>full</b> radius and then scaled by its
     * growth, so a growing cloud keeps the same puffs (and puff count) and only swells. CR17's {@link #write} built the
     * set from the grown radius, so the side-bubble count changed at 30, 60, 90 and 120 blocks: a growing cloud
     * re-shaped (popped) each time it crossed one. {@code hidden} opacity steps go into the count's fraction.
     */
    public static boolean writeGrown(Grid g, int ix, int iz, double cx, double cz, double fullRadius, double growth,
                                     double height, double base, double layerTop, long seed, int hidden) {
        double k = Double.isFinite(growth) ? Math.max(0, Math.min(1, growth)) : 0;
        double radius = fullRadius * k;
        if (g.channel(ix, iz, 0, 0) < 0) {
            return false;
        }
        if (!(Double.isFinite(cx) && Double.isFinite(cz) && Double.isFinite(base) && radius > 0 && height > 0
                && Double.isFinite(fullRadius) && Double.isFinite(height))) {
            CLAMPED.incrementAndGet();
            return false;
        }
        double full = Math.min(SIZE_LIMIT, fullRadius);
        double r = Math.min(SIZE_LIMIT, radius);
        double h = Math.min(SIZE_LIMIT, height);
        double top = Double.isFinite(layerTop) ? Math.min(NO_LAYER_TOP, layerTop) : NO_LAYER_TOP;
        if (full != fullRadius || h != height) {
            CLAMPED.incrementAndGet();
        }
        double[] puffs = new double[MAX_PUFFS * 4 + 1];
        int n = puffs(seed, full, h, puffs);
        double scale = full > 0 ? r / full : 0;
        int head = g.channel(ix, iz, T_HEAD, 0);
        Arrays.fill(g.data, head, head + TEXELS * 4, 0f);
        g.data[head] = (float) (cx - g.originX);
        g.data[head + 1] = (float) (cz - g.originZ);
        g.data[head + 2] = (float) r;
        g.data[head + 3] = (float) h;
        int layer = head + T_LAYER * 4;
        g.data[layer] = (float) base;
        g.data[layer + 1] = (float) top;
        g.data[layer + 2] = (float) (puffs[MAX_PUFFS * 4] * scale);
        g.data[layer + 3] = encodeCount(n, hidden);
        float[] chunks = SoftNoise64.chunks16(seed);
        System.arraycopy(chunks, 0, g.data, head + T_SEED * 4, 4);
        for (int j = 1; j < n; j++) {
            int at = head + (T_PUFF + j - 1) * 4;
            g.data[at] = (float) (puffs[j * 4] * scale);
            g.data[at + 1] = (float) (puffs[j * 4 + 1] * scale);
            g.data[at + 2] = (float) (puffs[j * 4 + 2] * scale);
            g.data[at + 3] = (float) puffs[j * 4 + 3];
        }
        return true;
    }

    /** What {@link #packGame} did: clouds written, clouds beyond the stepped range (not written), clouds dropped. */
    public record GamePack(int kept, int outOfRange, int dropped) {}

    /**
     * Packs the game's cumulus instances into {@code g} (cleared first) for a camera at ({@code camX}, {@code camY},
     * {@code camZ}): each cloud in the cell holding its centre, seeded by its {@link CumulusInstance#id()}, its puffs from
     * {@link #writeGrown}, and its opacity stepped down over the last 15% of {@code fieldRange} (design 1.7, "the fair
     * field dissolves block by block over the last 15%"): a cloud whose centre is beyond the range is not written. The
     * step a cloud is at depends only on its own centre's distance, so the hand-over is per object, never a seam. A
     * second cloud in one cell keeps the larger one, counted as dropped (it cannot happen on a cloud-space aligned grid).
     *
     * <p>CR18 fix round 1: each record's voxel tier goes into its {@code t1.y}, settled at the tier of its farthest point
     * from the camera (horizontally); {@link #setTiers} decides them for a camera height with a tier book instead.
     */
    public static GamePack packGame(List<CumulusInstance> instances, Grid g, double camX, double camZ, double fieldRange) {
        GamePack p = packCore(instances, g, camX, camZ, fieldRange);
        setTiers(instances, g, camX, Double.NaN, camZ, null, 0, 1, 0, 0);
        return p;
    }

    private static GamePack packCore(List<CumulusInstance> instances, Grid g, double camX, double camZ, double fieldRange) {
        Arrays.fill(g.data, 0f);
        if (instances == null) {
            return new GamePack(0, 0, 0);
        }
        double range = Double.isFinite(fieldRange) ? Math.max(0, fieldRange) : 0;
        int kept = 0;
        int out = 0;
        int dropped = 0;
        for (CumulusInstance c : instances) {
            if (c == null || !(Double.isFinite(c.x()) && Double.isFinite(c.z()) && Double.isFinite(c.radius())
                    && Double.isFinite(c.depth()) && Double.isFinite(c.growth()) && Double.isFinite(c.baseY()))) {
                dropped++;
                CLAMPED.incrementAndGet();
                continue;
            }
            int hidden = hiddenSteps(rangeVisibility(Math.hypot(c.x() - camX, c.z() - camZ), range));
            if (hidden >= FADE_STEPS) {
                out++;
                continue;
            }
            int ix = g.cellOf(g.originX, c.x());
            int iz = g.cellOf(g.originZ, c.z());
            double grown = Math.max(0, c.radius()) * Math.max(0, Math.min(1, c.growth()));
            if (ix < 0 || iz < 0) {
                out++;
                continue;
            }
            if (!(grown > 0) || !(c.depth() > 0)) {
                dropped++;
                continue;
            }
            int head = g.channel(ix, iz, T_HEAD, 0);
            if (g.data[head + 2] > 0) {
                dropped++;
                if (g.data[head + 2] >= grown) {
                    continue;
                }
                kept--;
            }
            if (writeGrown(g, ix, iz, c.x(), c.z(), c.radius(), c.growth(), c.depth(), c.baseY(), NO_LAYER_TOP, c.id(),
                    hidden)) {
                kept++;
            } else {
                dropped++;
            }
        }
        return new GamePack(kept, out, dropped);
    }

    /**
     * CR18 fix round 1: writes each packed cloud's voxel tier ({@link StyleCTiers}) into its record's {@code t1.y}
     * ({@link StyleCTiers#recordValue}): from its farthest point seen from ({@code camX}, {@code camY}, {@code camZ})
     * (a non-finite height measures horizontally), with the book's hysteresis and hand-over at time {@code now}, a phase
     * lasting {@code stepTicks}; a null book decides every cloud afresh, settled. Clouds the grid does not hold (dropped,
     * out of range) are left out of the book, which then forgets them. A cloud's key in the book is its id mixed with its
     * cloud-space cell (its position less the drift {@code driftX}, {@code driftZ}, in {@code g.cell} cells), since
     * {@link CumulusInstance#id()} repeats at distant cells.
     */
    public static void setTiers(List<CumulusInstance> instances, Grid g, double camX, double camY, double camZ,
                                StyleCTiers tiers, double now, long stepTicks, double driftX, double driftZ) {
        if (tiers != null) {
            tiers.begin();
        }
        if (instances != null) {
            for (CumulusInstance c : instances) {
                if (c == null || !(Double.isFinite(c.x()) && Double.isFinite(c.z()) && Double.isFinite(c.baseY())
                        && Double.isFinite(c.depth()))) {
                    continue;
                }
                int ix = g.cellOf(g.originX, c.x());
                int iz = g.cellOf(g.originZ, c.z());
                if (ix < 0 || iz < 0 || !g.occupied(ix, iz) || g.seed(ix, iz) != c.id()) {
                    continue;
                }
                int layer = g.channel(ix, iz, T_LAYER, 0);
                double d = StyleCTiers.farthest(camX, camY, camZ, c.x(), c.z(), g.data[layer + 2], c.baseY(),
                        c.baseY() + c.depth());
                float code;
                if (tiers == null) {
                    int n = StyleCTiers.choose(-1, d);
                    code = StyleCTiers.code(n, n, 0);
                } else {
                    long key = SoftNoise64.mix(c.id(), (long) Math.floor((c.x() - driftX) / g.cell),
                            (long) Math.floor((c.z() - driftZ) / g.cell));
                    code = tiers.update(key, d, now, stepTicks);
                }
                g.data[layer + 1] = StyleCTiers.recordValue(code);
            }
        }
        if (tiers != null) {
            tiers.end();
        }
    }

    /** The widest voxel a record is drawn at: its tier's or its previous tier's (0 for a record with no tier). */
    public static double tierWidth(Grid g, int ix, int iz) {
        int at = g.channel(ix, iz, T_LAYER, 1);
        if (at < 0) {
            return 0;
        }
        double code = StyleCTiers.recordCode(g.data[at]);
        return Math.max(StyleCTiers.newWidth(code), StyleCTiers.oldWidth(code));
    }

    /**
     * The stepped visibility of an object at {@code d} blocks in a range of {@code range}: 1 inside 85% of it, then
     * falling linearly to 0 at the range (the caller steps it into thirds with {@link #hiddenSteps}).
     */
    public static double rangeVisibility(double d, double range) {
        if (!(range > 0) || !Double.isFinite(d)) {
            return 0;
        }
        return Math.max(0, Math.min(1, (range - d) / (0.15 * range)));
    }

    /**
     * Marks the empty cells the march may skip, in their {@code t0.w}, where {@code deckNear} says no deck column lies
     * within reach: {@link #SKIP_FLAG} when the {@link #SKIP_REACH} neighbourhood (5 by 5) is empty too, which holds for
     * every voxel size; {@link #SKIP_FLAG_NEAR} when only the 3 by 3 neighbourhood is, which holds for voxels no wider than
     * {@link #nearSkipWidth} of the grid's widest cloud. The march then jumps the ray to the cell's far side: no voxel
     * centre it passes there can have density. Cells beyond the grid count as empty.
     *
     * @return the number of cells marked (either flag)
     */
    public static int markSkips(Grid g, java.util.function.BiPredicate<Integer, Integer> deckNear) {
        int side = g.side;
        // A summed-area table of occupied cells, so each neighbourhood test is four reads.
        int[] sum = new int[(side + 1) * (side + 1)];
        for (int iz = 0; iz < side; iz++) {
            for (int ix = 0; ix < side; ix++) {
                int occ = g.data[g.channel(ix, iz, T_HEAD, 2)] > 0 ? 1 : 0;
                sum[(iz + 1) * (side + 1) + ix + 1] = occ + sum[iz * (side + 1) + ix + 1] + sum[(iz + 1) * (side + 1) + ix]
                        - sum[iz * (side + 1) + ix];
            }
        }
        // CR18 fix round 1: a record drawn at its own tier is sampled up to 0.71 of that tier's width from the ray and
        // reaches its bound plus that width, so a near flag is safe only if every record two cells away keeps
        // bound + 1.71 w + 1 short of a cell (as nearSkipWidth asks of the walk's voxel).
        int[] wide = new int[(side + 1) * (side + 1)];
        for (int iz = 0; iz < side; iz++) {
            for (int ix = 0; ix < side; ix++) {
                int at = g.channel(ix, iz, T_HEAD, 0);
                int w = g.data[at + 2] > 0 && g.data[at + 4 + 2] + 1.71 * tierWidth(g, ix, iz) + 1 >= g.cell ? 1 : 0;
                wide[(iz + 1) * (side + 1) + ix + 1] = w + wide[iz * (side + 1) + ix + 1] + wide[(iz + 1) * (side + 1) + ix]
                        - wide[iz * (side + 1) + ix];
            }
        }
        int marked = 0;
        for (int iz = 0; iz < side; iz++) {
            for (int ix = 0; ix < side; ix++) {
                int at = g.channel(ix, iz, T_HEAD, 0);
                if (g.data[at + 2] > 0 || occupied(sum, side, ix, iz, 1) > 0
                        || deckNear != null && deckNear.test(ix, iz)) {
                    continue;
                }
                if (occupied(sum, side, ix, iz, SKIP_REACH) == 0) {
                    g.data[at + 3] = SKIP_FLAG;
                } else if (occupied(wide, side, ix, iz, SKIP_REACH) == 0) {
                    g.data[at + 3] = SKIP_FLAG_NEAR;
                } else {
                    continue;
                }
                marked++;
            }
        }
        return marked;
    }

    private static int occupied(int[] sum, int side, int ix, int iz, int reach) {
        int x0 = Math.max(0, ix - reach);
        int z0 = Math.max(0, iz - reach);
        int x1 = Math.min(side, ix + reach + 1);
        int z1 = Math.min(side, iz + reach + 1);
        return sum[z1 * (side + 1) + x1] - sum[z0 * (side + 1) + x1] - sum[z1 * (side + 1) + x0] + sum[z0 * (side + 1) + x0];
    }

    /**
     * The widest voxel for which a {@link #SKIP_FLAG_NEAR} cell may be skipped: a cloud two cells away has its centre a
     * whole cell (180 blocks) from the skipped cell, and reaches {@code bound + v} from it; a visited voxel's centre lies
     * within {@code v · sqrt 2 / 2} of the ray. So the near flag is safe while {@code bound + 1.71 v < cell}. Returns the
     * largest voxel width (4 · 2^n) that keeps it, or 0 when none does.
     */
    public static double nearSkipWidth(Grid g) {
        double maxBound = 0;
        for (int at = 0; at < g.data.length; at += TEXELS * 4) {
            if (g.data[at + 2] > 0) {
                maxBound = Math.max(maxBound, g.data[at + 6]);
            }
        }
        double width = 0;
        for (double v = 4; v <= 128; v *= 2) {
            if (maxBound + 1.71 * v + 1 < g.cell) {
                width = v;
            }
        }
        return width;
    }

    private static double finiteOrZero(double v) {
        if (Double.isFinite(v)) {
            return v;
        }
        CLAMPED.incrementAndGet();
        return 0;
    }

    /** Number of inputs clamped, replaced or refused since the process started. */
    public static long clampedInputs() {
        return CLAMPED.get();
    }
}
