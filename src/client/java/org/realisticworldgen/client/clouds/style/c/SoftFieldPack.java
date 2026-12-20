package org.realisticworldgen.client.clouds.style.c;

import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.CumulusField;
import org.realisticworldgen.client.clouds.CumulusInstance;
import org.realisticworldgen.client.clouds.FarStormScale;
import org.realisticworldgen.client.clouds.HazeModel;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.DoubleBinaryOperator;

/**
 * The CPU side of style C's field textures (CLOUD-RENDERER.md 2.4, "Field textures, all 2D"). The worker packs these
 * every 20 ticks; the render thread uploads them in {@code prepare}. This class only fills arrays and does the texel
 * addressing, so the layout is tested without the game. Nothing here throws on a numeric range: every bad value is
 * replaced by a neutral one and counted.
 *
 * <h2>The three textures (all 2D, because 26.3 has no arrays or 3D textures)</h2>
 * <ul>
 *   <li><b>Layer map</b>, 512 × 256 RGBA16F, 1 MB. Two 256 × 256 halves side by side at 64 blocks per texel, so the
 *       window is 16,384 blocks square. Half 0 is the low slab, half 1 the mid slab. Channels: r base Y, g top Y, b
 *       cover 0 to 1, a type ({@link #TYPE_NONE}, {@link #TYPE_CUMULUS}, {@link #TYPE_DECK}). Stored as half-float bits in
 *       a {@code short[]}. Texel {@code (tx, tz)} of half {@code h} is atlas texel {@code (h · 256 + tx, tz)}.
 *       The high slab is not packed: the design names two halves, and CR17/CR18 decide whether a third fits.
 *       A nimbostratus deck needs no flag here: the mid slab already runs from the low base to the mid top (LayerStack).</li>
 *   <li><b>Cumulus instances</b>, 140 × 140 RGBA32F, 0.3 MB, one texel per {@link CumulusField#CELL} (180-block) cell.
 *       Channels: r centre X, g centre Z (world blocks), b the footprint radius times the growth weight, a the depth in
 *       blocks. Growth is folded into the radius because style C's growth "scales bubble radii" (1.9). An empty texel is
 *       all zero (depth 0 is never a real cloud, since the depth is at least 20). A second cloud in one texel keeps the
 *       larger radius and is counted as dropped; drift can bring two candidates of neighbouring cells into one texel.</li>
 *   <li><b>Storm bubbles</b>, 128 × 16 RGBA32F, 32 KB. Row {@code slot} is one storm, slots 0 to 15. Texel 0 of a row is
 *       the storm header {@code (cx, cz, baseY, E)}. Texels 1 to 126 are up to {@link #BUBBLES_PER_STORM} bubbles, two
 *       texels each: {@code (x, y, z, radius)} then {@code (halfHeight, 0, 0, 0)}, all in <i>rendered</i> space (the
 *       display factor applied, as the reference builds them). Texel 127 is spare. Bubble capacity is 63, not the design's
 *       64, because the header takes one of the 128 texels; see the report.</li>
 * </ul>
 *
 * <p>The noise atlas is {@link SoftNoiseAtlas}. The march uniform is {@code CloudMarchUniform} in the gpu package.
 *
 * <p><b>CR17 amendment.</b> The march no longer reads the instance texture above: a texel cannot carry a cloud's
 * identity, so a cloud that drifted into the next texel changed shape. It reads {@link SoftCloudRecords} (each cloud's
 * stable 64-bit seed and its puff set) instead, and the storm's anvil and flanking line from {@link SoftStormPack}'s
 * storm texture beside this class's bubble texture. The instance texture and {@link #packInstances} stay for CR16's
 * picture and tests.
 *
 * <p>Pure: it imports only {@code java.*} and the planet's and the cloud scene's pure classes.
 */
public final class SoftFieldPack {
    /** Blocks per layer-map texel, in x and z (2.4). */
    public static final double BLOCKS_PER_TEXEL = 64.0;
    /** Texels per half of the layer map, in x and z. */
    public static final int HALF_TEXELS = 256;
    /** Layer-map size in texels: two halves side by side. */
    public static final int LAYER_WIDTH = 2 * HALF_TEXELS;
    public static final int LAYER_HEIGHT = HALF_TEXELS;
    /** Halves: low slab, then mid slab. */
    public static final int HALF_LOW = 0;
    public static final int HALF_MID = 1;
    /** Type codes in the layer map's alpha channel (the shader's {@code layer.a}). */
    public static final int TYPE_NONE = 0;
    public static final int TYPE_CUMULUS = 1;
    public static final int TYPE_DECK = 2;

    /** Instance texture side, in texels, and the cell size each texel covers (CumulusField's 180-block grid). */
    public static final int INSTANCE_SIDE = 140;
    public static final double INSTANCE_CELL = CumulusField.CELL;

    /** Storm bubble texture: slots (one storm per row) and texels per row. */
    public static final int BUBBLE_SLOTS = 16;
    public static final int BUBBLE_ROW_TEXELS = 128;
    /** Bubbles per storm: texels 1 to 126, two per bubble. */
    public static final int BUBBLES_PER_STORM = 63;

    /** Half-float range guard: values beyond this are clamped and counted (the largest half is 65504). */
    public static final double HALF_LIMIT = 60_000.0;
    /** Coordinates beyond this (blocks) are clamped and counted. */
    public static final double COORDINATE_LIMIT = 1e8;
    /** Storm bubble radii beyond this are clamped and counted; a radius of 0 or less marks an absent bubble. */
    public static final double RADIUS_LIMIT = 100_000.0;

    /** Sizes in bytes of the three field textures, as uploaded. */
    public static final int LAYER_BYTES = LAYER_WIDTH * LAYER_HEIGHT * 8;
    public static final int INSTANCE_BYTES = INSTANCE_SIDE * INSTANCE_SIDE * 16;
    public static final int BUBBLE_BYTES = BUBBLE_SLOTS * BUBBLE_ROW_TEXELS * 16;

    private static final AtomicLong CLAMPED = new AtomicLong();

    private SoftFieldPack() {}

    /** One storm bubble in rendered space. A bubble with a radius of 0 or less is absent and is not written. */
    public record StormBubble(double x, double y, double z, double radius, double halfHeight) {}

    /** A new, zeroed layer map: {@code LAYER_WIDTH × LAYER_HEIGHT × 4} half-floats. */
    public static short[] newLayerMap() {
        return new short[LAYER_WIDTH * LAYER_HEIGHT * 4];
    }

    /** A new, zeroed instance texture: {@code INSTANCE_SIDE² × 4} floats. */
    public static float[] newInstanceTexture() {
        return new float[INSTANCE_SIDE * INSTANCE_SIDE * 4];
    }

    /** A new, zeroed storm bubble texture: {@code BUBBLE_SLOTS × BUBBLE_ROW_TEXELS × 4} floats. */
    public static float[] newBubbleTexture() {
        return new float[BUBBLE_SLOTS * BUBBLE_ROW_TEXELS * 4];
    }

    // ---- layer map addressing -------------------------------------------------------------------------------

    /**
     * The index of the red channel of layer-map texel {@code (tx, tz)} of half {@code half}, in the {@code short[]}. The
     * index is -1 when the arguments are outside the layer map (counted), so a caller cannot write out of range.
     */
    public static int layerChannel(int half, int tx, int tz, int channel) {
        if (half < 0 || half > 1 || tx < 0 || tx >= HALF_TEXELS || tz < 0 || tz >= LAYER_HEIGHT || channel < 0 || channel > 3) {
            CLAMPED.incrementAndGet();
            return -1;
        }
        int column = half * HALF_TEXELS + tx;
        return (tz * LAYER_WIDTH + column) * 4 + channel;
    }

    /**
     * The layer-map texel index along one axis that holds world coordinate {@code world}, for a map whose texel 0 starts
     * at {@code origin}. Returns -1 when the coordinate is outside the 256-texel half-range, and is not counted: that is
     * the normal case at the edge of the window.
     */
    public static int texelOf(double origin, double world) {
        double t = Math.floor((world - origin) / BLOCKS_PER_TEXEL);
        if (!(t >= 0 && t < HALF_TEXELS)) {
            return -1;
        }
        return (int) t;
    }

    /** The world coordinate of the centre of texel {@code t} on the axis that starts at {@code origin}. */
    public static double texelCentre(double origin, int t) {
        return origin + (t + 0.5) * BLOCKS_PER_TEXEL;
    }

    /**
     * Packs the layer map for a window whose texel (0, 0) starts at ({@code originX}, {@code originZ}). Each texel is one
     * {@link CloudSource#layers} call at the texel centre. The low slab goes to half 0, the mid slab to half 1.
     *
     * <p>Low type: {@link LayerStack#CUMULUS} gives {@link #TYPE_CUMULUS}; stratus and stratocumulus give
     * {@link #TYPE_DECK}; fog and none give {@link #TYPE_NONE}. The mid slab is a deck where its cover is above 0.
     *
     * @return the number of texels with a value replaced or clamped (heights beyond the half-float guard, a non-finite
     *     height, or a cover outside [0, 1])
     */
    public static int packLayers(CloudSource source, double groundY, double originX, double originZ, short[] out) {
        if (out == null || out.length < LAYER_WIDTH * LAYER_HEIGHT * 4) {
            CLAMPED.incrementAndGet();
            return 0;
        }
        LayerPacker packer = new LayerPacker(source, groundY, originX, originZ, out);
        packer.run(Long.MAX_VALUE);
        return packer.replaced();
    }

    /**
     * A resumable {@link #packLayers}: {@link #run} packs texels (one {@link CloudSource#layers} call each, row by row)
     * until the deadline passes, and a later call continues where it stopped. The output equals the one-shot pack's.
     */
    public static final class LayerPacker {
        private final CloudSource source;
        private final DoubleBinaryOperator groundAt;
        private final double ground, originX, originZ;
        private final short[] out;
        private final LayerStack stack = new LayerStack();
        private int next;
        private int replaced;
        private int x0, z0, width = HALF_TEXELS, total = HALF_TEXELS * LAYER_HEIGHT;

        public LayerPacker(CloudSource source, double groundY, double originX, double originZ, short[] out) {
            this(source, groundY, originX, originZ, out, null);
        }

        LayerPacker(CloudSource source, double groundY, double originX, double originZ, short[] out, DoubleBinaryOperator groundAt) {
            this.source = source;
            this.groundAt = groundAt;
            this.ground = Double.isFinite(groundY) ? groundY : HazeModel.SEA_LEVEL_Y;
            this.originX = originX;
            this.originZ = originZ;
            this.out = out;
        }

        /** Texels packed so far. */
        public int done() {
            return next;
        }

        /** Limit a fresh, zeroed field to the rectangle reached by view and light rays. */
        void restrict(int x0, int z0, int x1, int z1) {
            if (next != 0 || x0 < 0 || z0 < 0 || x1 > HALF_TEXELS || z1 > LAYER_HEIGHT || x1 <= x0 || z1 <= z0) {
                throw new IllegalArgumentException("invalid layer capture bounds");
            }
            this.x0 = x0;
            this.z0 = z0;
            width = x1 - x0;
            total = width * (z1 - z0);
        }

        public boolean finished() {
            return next >= total;
        }

        public int replaced() {
            return replaced;
        }

        /**
         * Packs texels until {@code deadlineNanos} ({@link System#nanoTime} base) has passed, checked after every
         * {@link CloudSource#layers} call (so a slice overruns by at most one call), and at least one texel per call.
         * With {@link Long#MAX_VALUE} the clock is not read.
         *
         * @return true once every texel is packed
         */
        public boolean run(long deadlineNanos) {
            boolean timed = deadlineNanos != Long.MAX_VALUE;
            while (next < total) {
                int tz = z0 + next / width;
                int tx = x0 + next % width;
                double wx = texelCentre(originX, tx);
                double wz = texelCentre(originZ, tz);
                // The camera's chunk height must never lift the entire cloud window when crossing a cliff.
                double gy = groundAt == null ? ground : groundAt.applyAsDouble(wx, wz);
                stack.clear(gy);
                source.layers(wx, wz, gy, stack);
                double floor = Double.isFinite(gy) ? gy : HazeModel.SEA_LEVEL_Y;
                int low = layerChannel(HALF_LOW, tx, tz, 0);
                int mid = layerChannel(HALF_MID, tx, tz, 0);
                int lowType = stack.lowType == LayerStack.CUMULUS ? TYPE_CUMULUS
                        : (stack.lowType == LayerStack.STRATUS || stack.lowType == LayerStack.STRATOCUMULUS) ? TYPE_DECK
                        : TYPE_NONE;
                int r = 0;
                r += writeHalf(out, low, stack.lowBaseY, floor);
                r += writeHalf(out, low + 1, stack.lowTopY, floor);
                r += writeCover(out, low + 2, stack.lowCover);
                out[low + 3] = Float.floatToFloat16((float) (lowType == TYPE_NONE || !(stack.lowCover > 0) ? TYPE_NONE : lowType));
                int midType = stack.midCover > 0 ? TYPE_DECK : TYPE_NONE;
                r += writeHalf(out, mid, stack.midBaseY, floor);
                r += writeHalf(out, mid + 1, stack.midTopY, floor);
                r += writeCover(out, mid + 2, stack.midCover);
                out[mid + 3] = Float.floatToFloat16((float) midType);
                if (r > 0) {
                    replaced++;
                }
                next++;
                if (timed && System.nanoTime() - deadlineNanos >= 0) {
                    break;
                }
            }
            return next >= total;
        }
    }

    /** Writes one half-float height, clamped and counted; returns 1 if the value was replaced, else 0. */
    private static int writeHalf(short[] out, int at, double value, double fallback) {
        double v = value;
        int replaced = 0;
        if (!Double.isFinite(v)) {
            v = fallback;
            replaced = 1;
        }
        if (v > HALF_LIMIT || v < -HALF_LIMIT) {
            v = Math.max(-HALF_LIMIT, Math.min(HALF_LIMIT, v));
            replaced = 1;
        }
        if (replaced == 1) {
            CLAMPED.incrementAndGet();
        }
        out[at] = Float.floatToFloat16((float) v);
        return replaced;
    }

    private static int writeCover(short[] out, int at, double cover) {
        double c = cover;
        int replaced = 0;
        if (!Double.isFinite(c)) {
            c = 0;
            replaced = 1;
        } else if (c < 0 || c > 1) {
            c = Math.max(0, Math.min(1, c));
            replaced = 1;
        }
        if (replaced == 1) {
            CLAMPED.incrementAndGet();
        }
        out[at] = Float.floatToFloat16((float) c);
        return replaced;
    }

    /** Reads one channel of a layer-map texel back as a float (for tests and previews). */
    public static float layerValue(short[] map, int half, int tx, int tz, int channel) {
        int at = layerChannel(half, tx, tz, channel);
        return at < 0 ? 0f : Float.float16ToFloat(map[at]);
    }

    // ---- cumulus instance texture ---------------------------------------------------------------------------

    /** The texel column or row that holds world coordinate {@code world} in a window starting at {@code origin}; -1 outside. */
    public static int instanceCell(double origin, double world) {
        double t = Math.floor((world - origin) / INSTANCE_CELL);
        if (!(t >= 0 && t < INSTANCE_SIDE)) {
            return -1;
        }
        return (int) t;
    }

    /** The float index of channel {@code channel} of instance texel {@code (ix, iz)}. */
    public static int instanceChannel(int ix, int iz, int channel) {
        if (ix < 0 || ix >= INSTANCE_SIDE || iz < 0 || iz >= INSTANCE_SIDE || channel < 0 || channel > 3) {
            CLAMPED.incrementAndGet();
            return -1;
        }
        return (iz * INSTANCE_SIDE + ix) * 4 + channel;
    }

    /**
     * Packs the cumulus instances into the window whose texel (0, 0) starts at ({@code originX}, {@code originZ}). The
     * array is cleared first. Instances outside the window are dropped. A texel already holding a cloud with a larger
     * radius keeps it.
     *
     * @return the number of instances dropped (outside the window, non-finite, or lost to a larger neighbour)
     */
    public static int packInstances(List<CumulusInstance> instances, double originX, double originZ, float[] out) {
        if (out == null || out.length < INSTANCE_SIDE * INSTANCE_SIDE * 4) {
            CLAMPED.incrementAndGet();
            return instances == null ? 0 : instances.size();
        }
        Arrays.fill(out, 0f);
        if (instances == null) {
            return 0;
        }
        int dropped = 0;
        for (CumulusInstance c : instances) {
            if (c == null || !(Double.isFinite(c.x()) && Double.isFinite(c.z()) && Double.isFinite(c.radius())
                    && Double.isFinite(c.depth()) && Double.isFinite(c.growth()))) {
                dropped++;
                CLAMPED.incrementAndGet();
                continue;
            }
            int ix = instanceCell(originX, c.x());
            int iz = instanceCell(originZ, c.z());
            if (ix < 0 || iz < 0) {
                dropped++;
                continue;
            }
            double g = Math.max(0, Math.min(1, c.growth()));
            double radius = Math.max(0, Math.min(RADIUS_LIMIT, c.radius())) * g;
            double depth = Math.max(0, Math.min(RADIUS_LIMIT, c.depth()));
            if (!(radius > 0) || !(depth > 0)) {
                dropped++;
                continue;
            }
            int at = instanceChannel(ix, iz, 0);
            if (out[at + 3] > 0 && out[at + 2] >= radius) {
                dropped++;
                continue;
            }
            if (out[at + 3] > 0) {
                dropped++;
            }
            out[at] = (float) c.x();
            out[at + 1] = (float) c.z();
            out[at + 2] = (float) radius;
            out[at + 3] = (float) depth;
        }
        return dropped;
    }

    // ---- storm bubble texture -------------------------------------------------------------------------------

    /** The float index of channel {@code channel} of bubble-texture texel {@code column} in row {@code slot}; -1 if outside. */
    public static int bubbleChannel(int slot, int column, int channel) {
        if (slot < 0 || slot >= BUBBLE_SLOTS || column < 0 || column >= BUBBLE_ROW_TEXELS || channel < 0 || channel > 3) {
            CLAMPED.incrementAndGet();
            return -1;
        }
        return (slot * BUBBLE_ROW_TEXELS + column) * 4 + channel;
    }

    /**
     * Writes one storm into row {@code slot}: the header texel {@code (cx, cz, baseY, E)} and up to
     * {@link #BUBBLES_PER_STORM} bubbles, in rendered space. The row is cleared first. The display factor {@code E} is
     * clamped to [1, {@link FarStormScale#E_MAX}]; {@code baseY} to the physics range; coordinates and radii to their
     * guards. A bubble with a radius of 0 or less is absent and is not counted as dropped.
     *
     * @return the number of values replaced plus the bubbles beyond the capacity; 0 for a clean storm
     */
    public static int packStorm(float[] out, int slot, double cx, double cz, double baseY, double stretch,
                                List<StormBubble> bubbles) {
        if (out == null || out.length < BUBBLE_SLOTS * BUBBLE_ROW_TEXELS * 4) {
            CLAMPED.incrementAndGet();
            return 1;
        }
        if (slot < 0 || slot >= BUBBLE_SLOTS) {
            CLAMPED.incrementAndGet();
            return 1;
        }
        int replaced = 0;
        int row = slot * BUBBLE_ROW_TEXELS * 4;
        Arrays.fill(out, row, row + BUBBLE_ROW_TEXELS * 4, 0f);

        double hx = clampCoordinate(cx);
        double hz = clampCoordinate(cz);
        double hy = Double.isFinite(baseY) ? Math.max(CloudGeometry.MIN_Y, Math.min(CloudGeometry.Y_MAX, baseY)) : CloudGeometry.MIN_Y;
        double e = Double.isFinite(stretch) ? Math.max(1.0, Math.min(FarStormScale.E_MAX, stretch)) : 1.0;
        replaced += replacedIf(hx != cx) + replacedIf(hz != cz) + replacedIf(hy != baseY) + replacedIf(e != stretch);
        out[row] = (float) hx;
        out[row + 1] = (float) hz;
        out[row + 2] = (float) hy;
        out[row + 3] = (float) e;

        if (bubbles == null) {
            return replaced;
        }
        int written = 0;
        for (StormBubble b : bubbles) {
            if (b == null) {
                replaced++;
                CLAMPED.incrementAndGet();
                continue;
            }
            if (!(b.radius() > 0)) {
                continue;
            }
            if (written == BUBBLES_PER_STORM) {
                replaced++;
                continue;
            }
            double bx = clampCoordinate(b.x());
            double bz = clampCoordinate(b.z());
            double by = clampY(b.y());
            double br = Double.isFinite(b.radius()) ? Math.min(RADIUS_LIMIT, b.radius()) : 0;
            double bh = Double.isFinite(b.halfHeight()) ? Math.max(0, Math.min(RADIUS_LIMIT, b.halfHeight())) : 0;
            replaced += replacedIf(bx != b.x()) + replacedIf(bz != b.z()) + replacedIf(by != b.y())
                    + replacedIf(br != b.radius()) + replacedIf(bh != b.halfHeight());
            int column = 1 + 2 * written;
            int a = row + column * 4;
            out[a] = (float) bx;
            out[a + 1] = (float) by;
            out[a + 2] = (float) bz;
            out[a + 3] = (float) br;
            out[a + 4] = (float) bh;
            written++;
        }
        return replaced;
    }

    /** 1 when a value was replaced (and it is counted), else 0. */
    private static int replacedIf(boolean replaced) {
        if (replaced) {
            CLAMPED.incrementAndGet();
            return 1;
        }
        return 0;
    }

    /** Clamps a horizontal coordinate to the guard, or replaces a non-finite one by 0. */
    private static double clampCoordinate(double v) {
        if (!Double.isFinite(v)) {
            return 0;
        }
        return Math.max(-COORDINATE_LIMIT, Math.min(COORDINATE_LIMIT, v));
    }

    /** Clamps a rendered height to the guard, or replaces a non-finite one by the build floor. */
    private static double clampY(double v) {
        if (!Double.isFinite(v)) {
            return CloudGeometry.MIN_Y;
        }
        return Math.max(-COORDINATE_LIMIT, Math.min(COORDINATE_LIMIT, v));
    }

    /** Reads one storm header or bubble channel back as a float (for tests and previews). */
    public static float bubbleValue(float[] texture, int slot, int column, int channel) {
        int at = bubbleChannel(slot, column, channel);
        return at < 0 ? 0f : texture[at];
    }

    /** Number of inputs that were clamped or replaced since the process started. */
    public static long clampedInputs() {
        return CLAMPED.get();
    }
}
