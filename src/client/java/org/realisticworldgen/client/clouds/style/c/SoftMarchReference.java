package org.realisticworldgen.client.clouds.style.c;

import java.util.stream.IntStream;

/**
 * CR17: the CPU mirror of {@code rwg_cloud_march.fsh}. It is a port of the style C reference ({@code SoftCloudField} and
 * {@code SoftCloudRenderer} on branch {@code clouds/style-c}) that reads its clouds from the packed field textures, and
 * the shader follows it function for function. Fed the reference's own scene ({@link SoftMarchParityScene}), it
 * reproduces the reference's cloud-only picture (CR17 criterion: within 2/255 on S1 and S3 at 160 × 90).
 *
 * <h2>What it ports, exactly</h2>
 * <ul>
 *   <li><b>Noise:</b> the reference's 64-bit value noise, fbm and billow ({@link SoftNoise64}); the shader carries the
 *       64-bit hash as {@code uvec2}. The CR16 atlas remains as noise mode 1, a cheaper stand-in that is not the
 *       reference (see {@link Frame#noiseMode}).</li>
 *   <li><b>Cumulus:</b> each cloud is a {@link SoftCloudRecords} record holding its stable 64-bit seed and the puff set
 *       built from it, so a cloud keeps its shape whichever grid cell holds it; the noise is sampled at the world point
 *       minus the field's drift ({@link Frame#driftX}), so a drifting cloud carries its noise along.</li>
 *   <li><b>Decks</b> from the layer map, with the reference's ragged base, rolling top and scud; <b>storms</b> with the
 *       bubble tower (CR16 bubble texture), the anvil and the flanking line ({@link SoftStormPack}).</li>
 *   <li><b>Light:</b> the reference's light march (26 steps to the key light, 20 upward, inside the field's own
 *       {@code yMin..yMax}), two-lobe phase, multiple-scattering leak, diffuse transmission, vanilla face factors, the
 *       sky-dome ambient from the zenith and horizon colours, the ground bounce; then the aerial haze toward the sky
 *       colour of the ray direction ({@code cloud_haze} of the shared include) and the luminance bands.</li>
 *   <li><b>March:</b> the exact voxel DDA (4 blocks to 600, doubling with distance to 128, half as tall), starting at
 *       the field's lowest point; one flat colour and one quantised opacity per voxel.</li>
 * </ul>
 *
 * <h2>Reference mode and game mode</h2>
 * The CR17 golden is the reference's cloud-only picture (no rain, no air light), and the reference parity scenes run in
 * <b>reference mode</b>, exactly as CR17 ported it. CR18's <b>game mode</b> ({@link Frame#game}) is what style C draws
 * in the game: object-relative noise, stepped per-object fades, the deck window fade, the density scale, the
 * empty-space skips, and the reference's rain voxels (on the shared {@code RainShaft}, not the reference's deck veils)
 * and its air light (12 samples instead of 28, stopped at the ground reference). The reference's per-voxel colour cache
 * is a CPU shortcut; the mirror shades every voxel per ray, as the shader must.
 *
 * <p>CR18 fix round 1, game mode: every cumulus record and storm part is drawn on its <b>own voxel tier</b>
 * ({@link StyleCTiers}; {@link #viewDensity}): the view march samples it at the centre of its voxel of that width, shades
 * that object voxel and shares its opacity over the walk voxels inside it ({@link #subAlpha}), and hands a tier change
 * over in stepped opacity (a storm part's tier comes from its nearest point, CR18 fix round 2: it is sampled at
 * {@code max(tier, walk voxel)}, so the near side of a kilometre-wide anvil keeps the walk's fine voxel and its far side
 * falls back to the walk's own). The walk steps at the narrowest storm tier inside the storms' parts ({@link #walkWidth}),
 * sphere-traces inside their envelope ({@link #stormSkip}), widens the cumulus band by the record tiers it can meet
 * ({@link Frame#cumulusTierMap}), and a ray that runs out of steps inside a deck finishes with the deck ({@link #capFill}).
 * The decks sample noise periodic on {@link #DECK_PERIOD} blocks ({@link #deckDensityGame}).
 *
 * <h2>Shader agreement</h2>
 * Nothing here executes the GLSL. {@code SoftMarchGoldenTests} pins the shader's 64-bit hash path against this class
 * through {@link SoftNoise64#latticeTop24ViaU32} (the shader's integer code written in Java) and checks that the
 * shader text carries the same constants, step counts and thresholds. The shader computes in 32-bit floats where this
 * class uses doubles, and keeps 24 bits of each lattice hash where the reference keeps 53.
 *
 * <p>Pure: {@code java.*} only. Nothing here throws on a bad value; non-finite ray components are replaced.
 */
public final class SoftMarchReference {
    /** Blocks the march may travel from the camera (the reference's {@code MAX_DIST}). */
    public static final double MAX_DIST = 30000.0;
    /** Light march range and step counts (sun and upward). */
    public static final double LIGHT_T_MAX = 6000.0;
    public static final int LIGHT_STEPS_SUN = 26;
    public static final int LIGHT_STEPS_UP = 20;
    /** The shader's fixed loop bound of the view march; the frame's step cap is clamped to it. */
    public static final int MARCH_LOOP_LIMIT = 4096;
    public static final double SIGMA_VIEW = 0.80;
    public static final double SIGMA_LIGHT = 0.11;
    /** Grass-and-soil albedo that lights the bases from below. */
    public static final double[] GROUND_ALBEDO = {0.16, 0.19, 0.12};
    /** Noise modes: the reference's 64-bit value noise, or the CR16 atlas (cheaper, not the reference). */
    public static final int NOISE_ANALYTIC = 0;
    public static final int NOISE_ATLAS = 1;

    static final int TYPE_CUMULUS = SoftFieldPack.TYPE_CUMULUS;
    static final int TYPE_DECK = SoftFieldPack.TYPE_DECK;
    private static final int BUBBLE_ROW = SoftFieldPack.BUBBLE_ROW_TEXELS;
    private static final int BUBBLE_SLOTS = SoftFieldPack.BUBBLE_SLOTS;
    private static final int BUBBLES = SoftFieldPack.BUBBLES_PER_STORM;
    private static final int LAYER_W = SoftFieldPack.LAYER_WIDTH;
    private static final int HALF = SoftFieldPack.HALF_TEXELS;
    private static final int REC = SoftCloudRecords.TEXELS;

    /** The packed inputs, as the shader's samplers see them. */
    public static final class Fields {
        public final short[] layers;
        public final SoftCloudRecords.Grid records;
        public final float[] bubbles;
        public final float[] storms;
        /** The CR16 noise atlas, read only in noise mode 1; may be null. */
        public final byte[] noise;

        /** Wraps the arrays (not copied). Throws only on a wrong size, which is a programming error. */
        public Fields(short[] layers, SoftCloudRecords.Grid records, float[] bubbles, float[] storms, byte[] noise) {
            if (layers.length < LAYER_W * SoftFieldPack.LAYER_HEIGHT * 4 || records == null
                    || bubbles.length < BUBBLE_SLOTS * BUBBLE_ROW * 4 || storms.length < SoftStormPack.newStormTexture().length
                    || noise != null && noise.length < SoftNoiseAtlas.BYTES) {
                throw new IllegalArgumentException("field array too small");
            }
            this.layers = layers;
            this.records = records;
            this.bubbles = bubbles;
            this.storms = storms;
            this.noise = noise;
        }
    }

    /** The uniform values of one frame ({@code CloudFrame}, {@code CloudMarch} and {@code CloudMarchField}). */
    public static final class Frame {
        /** Unit vector toward the key light (sun by day, moon at night). */
        public double lightX, lightY = 1, lightZ;
        /** Key-light colour, linear. */
        public double[] lightColour = new double[3];
        /** Whether the key light is the sun (else the moon, opposite the sun). */
        public boolean lightIsSun = true;
        /** Sky colours, linear: the zenith, the horizon, the sunrise and sunset glow and its weight. */
        public double[] skyZenith = new double[3];
        public double[] skyHorizon = new double[3];
        public double[] glowColour = new double[3];
        public double glowAlpha;
        /** Haze: 1 / visibility length, scale height, camera Y, ground Y (the shared {@code cloud_haze}). */
        public double hazeInvLength, hazeHeight = 160, hazeCameraY, hazeGroundY = 63;
        /** Whiteout weight 0 to 1 (haze is at least this). */
        public double whiteout;
        /** {@code FarParams.w}: one over the haze quantisation steps (the include clamps it to at least 1/1000). */
        public double hazeQuantum;
        /** Luminance bands ({@code TimeStyle.z}). */
        public double bands = 9;
        /** Step cap of one ray ({@code CameraPos.w}), clamped to {@link #MARCH_LOOP_LIMIT}. */
        public int stepCap = 4000;
        /** The cloud distance fade end in blocks ({@code CloudFrame.TimeStyle.w}, CloudDistanceFade); 0 is no fade. */
        public double fadeEnd = 0;
        /** The field's vertical extent: the lowest point a ray marches from, and the cloud slab {@code yMin..yMax}. */
        public double slabLowest, fieldYMin, fieldYMax;
        /** Share of the ground under cloud shadow (dims the bounce light into bases). */
        public double groundShade;
        /** Seeds of the low and mid deck slabs. */
        public long deckSeedLow, deckSeedMid;
        /**
         * {@code DriftAndTier.xy}. Reference mode: the drift of the cumulus field since its noise was anchored. Game mode:
         * the deck noise shift ({@code StyleCScene.deckNoiseShift}), added to the point in the camera frame.
         */
        public double driftX, driftZ;
        /** {@link #NOISE_ANALYTIC} or {@link #NOISE_ATLAS}. */
        public int noiseMode = NOISE_ANALYTIC;
        /**
         * CR18 game mode ({@code DriftAndTier.z = 1}). Every noise is sampled relative to its own object, so nothing
         * changes with drift, storm motion, growth or the camera's 65,536-block frame: a cumulus relative to its
         * record's centre and base, a storm's tower, sag and streaks relative to its centre and base (seeded by its own
         * id), a flank tower relative to its own centre. Decks sample noise periodic on {@link #DECK_PERIOD} at the
         * point in the camera frame plus {@link #driftX} ({@link #deckDensityGame}). Records and storms carry stepped opacity; the deck layer fades in
         * smoothly over the last 15% of its window; {@link #densityScale} dims everything (the first-data ramp, stepped).
         * The reference parity scenes leave this off: their pictures are CR17's, exactly.
         */
        public boolean game;
        /** Live atlas only. The probe leaves page -1 for its original unfiltered single map. */
        public int deckPage = -1;
        public double previousTexelX, previousTexelZ, deckWeight = 1;
        short[] previousLayers;
        /** Game mode: every density times this ({@code DriftAndTier.w}). */
        public double densityScale = 1;
        /** Game mode effects ({@code CameraLocal.w} bits 1 and 2): rain shafts under storms, crepuscular air light. */
        public boolean rain, airLight;
        /** Game mode: skip empty record cells and the air outside the record grid (tests turn it off to compare). */
        public boolean skip = true;
        /** Game mode: the record grid's drift since it was packed ({@code RecordGrid.xy} moves by this each frame). */
        public double recordShiftX, recordShiftZ;
        /**
         * Game mode ({@code Bands}): the cumulus' lowest base and highest top, and the decks' lowest density (base - 40)
         * and highest (top + 12); outside the storm envelope the march jumps from one band to the next ({@link #bandSkip}
         * widens them for the voxel). Low above high is an empty band.
         */
        public double cumulusBandLow = 1, cumulusBandHigh = 0, deckBandLow = 1, deckBandHigh = 0;
        /** Game mode ({@code AnchorPos.w}): the widest voxel a near-flagged empty cell may be skipped at (0: never). */
        public double skipNearWidth;
        /**
         * CR18 fix round 1, game mode ({@code Tiers.x}): for each walk voxel width (4 to 128, three bits each, lowest
         * first), the widest record tier a walk voxel of that width can sample ({@link #tierMapWidth}); the cumulus band
         * is widened by it. 0 everywhere: no record wider than the walk's voxel.
         */
        public int cumulusTierMap;
        /**
         * CR18 fix round 1, game mode ({@code Tiers.y}, {@code Tiers.z}): for each walk voxel width {@code v} (8 bits each,
         * three per value, lowest first), the ray distance in units of {@code v}, rounded down, before which no record
         * wider than {@code v} can be met (255: none); the cumulus band is widened by the tier map only from there.
         */
        public int cumulusTierFromLow = 0xFFFFFF, cumulusTierFromHigh = 0xFFFFFF;
    }

    /** CR18 rain voxels (the reference's rain branch): extinction per block at density 1 and the grey-blue colour. */
    public static final double RAIN_SIGMA = 0.004;
    static final double[] RAIN_COLOUR = {srgbToLinear(0x8C / 255.0), srgbToLinear(0x98 / 255.0), srgbToLinear(0xA8 / 255.0)};
    /** CR18 air light: samples along the ray, range, and each sample's light march (footprint, steps). */
    public static final int AIR_SAMPLES = 12;
    public static final double AIR_RANGE = 14000;
    public static final double AIR_FOOTPRINT = 48;
    public static final int AIR_LIGHT_STEPS = 6;
    /** CR18: horizontal margin around a storm's density bound inside which the march evaluates storms and rain. */
    public static final double STORM_ENVELOPE_MARGIN = 256;
    /** The deck layer fades over this last share of the layer window's half width. */
    public static final double WINDOW_FADE_FRACTION = 0.15;

    /** The camera and the ray mapping: the shader's {@code CloudMarch.InvViewProj}, {@code CameraPos} and {@code FieldOrigin}. */
    public static final class Camera {
        /** Camera world position. */
        public double x, y, z;
        /** Clip to camera-relative far point, column-major, 16 values (the shader's {@code InvViewProj}). */
        public final double[] invViewProj = new double[16];
        /** Layer-map origin: world X and Z of texel (0, 0), and blocks per texel. */
        public double originX, originZ, blocksPerTexel = SoftFieldPack.BLOCKS_PER_TEXEL;
    }

    private final Fields f;
    private final Frame fr;
    private final Camera cam;
    private final int width;
    private final int height;
    private final double[] skyAmbient = new double[3];
    private final double sunX, sunY, sunZ;

    public SoftMarchReference(Fields fields, Frame frame, Camera camera, int width, int height) {
        this.f = fields;
        this.fr = frame;
        this.cam = camera;
        this.width = Math.max(1, width);
        this.height = Math.max(1, height);
        for (int i = 0; i < 3; i++) {
            skyAmbient[i] = (0.55 * frame.skyZenith[i] + 0.45 * frame.skyHorizon[i]) * 0.85;
        }
        double s = frame.lightIsSun ? 1 : -1;
        sunX = s * frame.lightX;
        sunY = s * frame.lightY;
        sunZ = s * frame.lightZ;
    }

    /** This mirror's frame (tests). */
    Frame fr() {
        return fr;
    }

    /** This mirror's fields (tests). */
    Fields fieldsForTests() {
        return f;
    }

    /** The per-pixel output: encoded colour (r, g, b, premultiplied by the opacity), opacity {@code 1 - T}, hit distance. */
    public static final class Pixel {
        public double r, g, b, alpha, hit;
    }

    /** Renders all pixels in parallel. Index {@code py * width + px}. */
    public Pixel[] render() {
        Pixel[] out = new Pixel[width * height];
        IntStream.range(0, height).parallel().forEach(py -> {
            for (int px = 0; px < width; px++) {
                out[py * width + px] = pixel(px, py);
            }
        });
        return out;
    }

    /** One pixel: ray from the frame, march, then the composite's encoding. */
    public Pixel pixel(int px, int py) {
        double[] d = new double[3];
        ray(px, py, d);
        double[] acc = new double[3];
        double[] hit = new double[1];
        double t = march(d[0], d[1], d[2], acc, hit);
        Pixel p = new Pixel();
        double[] c = encode(acc[0], acc[1], acc[2]);
        p.r = c[0];
        p.g = c[1];
        p.b = c[2];
        p.alpha = 1 - t;
        p.hit = hit[0];
        return p;
    }

    /** The shader's ray: clip (x, y, 0, 1) through the inverse view-projection, then normalised. Non-finite becomes +Z. */
    void ray(int px, int py, double[] d) {
        double ndcX = 2 * (px + 0.5) / width - 1;
        double ndcY = 1 - 2 * (py + 0.5) / height;
        double[] m = cam.invViewProj;
        double x = m[0] * ndcX + m[4] * ndcY + m[12];
        double y = m[1] * ndcX + m[5] * ndcY + m[13];
        double z = m[2] * ndcX + m[6] * ndcY + m[14];
        double w = m[3] * ndcX + m[7] * ndcY + m[15];
        if (!(w != 0 && Double.isFinite(w))) {
            w = 1;
        }
        x /= w;
        y /= w;
        z /= w;
        double l = Math.sqrt(x * x + y * y + z * z);
        if (!(l > 0 && Double.isFinite(l))) {
            d[0] = 0;
            d[1] = 0;
            d[2] = 1;
            return;
        }
        d[0] = x / l;
        d[1] = y / l;
        d[2] = z / l;
    }

    // ------------------------------------------------------------------------------------------------ noise ---

    /** One value-noise sample in the frame's noise mode. */
    double noise(long seed, double x, double y, double z) {
        if (fr.noiseMode == NOISE_ATLAS && f.noise != null) {
            // Mode 1: the CR16 atlas, offset per seed by its three low 16-bit chunks (not the reference's values).
            double ox = (seed & 0xFFFF) * (SoftNoiseAtlas.PERIOD / 65536.0);
            double oy = ((seed >>> 16) & 0xFFFF) * (SoftNoiseAtlas.PERIOD / 65536.0);
            double oz = ((seed >>> 32) & 0xFFFF) * (SoftNoiseAtlas.PERIOD / 65536.0);
            return SoftNoiseAtlas.noise3(f.noise, x + ox, y + oy, z + oz);
        }
        return SoftNoise64.value(seed, x, y, z);
    }

    /** The reference's billow; an octave whose prefilter weight is 0 is not sampled (its term is exactly 0). */
    double billow(long seed, double x, double y, double z, int octaves, double minWave) {
        double sum = 0;
        double amp = 0.5;
        double norm = 0;
        double wave = 1;
        for (int o = 0; o < octaves; o++) {
            double k = Math.min(1, Math.max(0, (wave - minWave) / Math.max(1e-9, minWave)));
            double n = k > 0 ? 1 - Math.abs(2 * noise(seed + o * SoftNoise64.BILLOW_STEP, x, y, z) - 1) : 0;
            sum += amp * k * n + amp * (1 - k) * 0.62;
            norm += amp;
            x = x * 2.07 + 11.3;
            y = y * 2.07 + 5.1;
            z = z * 2.07 + 7.7;
            amp *= 0.5;
            wave *= 0.483;
        }
        return sum / norm;
    }

    /** The reference's fbm3. */
    double fbm3(long seed, double x, double y, double z, int octaves) {
        double sum = 0;
        double amp = 0.5;
        double norm = 0;
        for (int o = 0; o < octaves; o++) {
            sum += amp * noise(seed + o * SoftNoise64.FBM_STEP, x, y, z);
            norm += amp;
            x = x * 2.03 + 17.1;
            y = y * 2.03 + 3.7;
            z = z * 2.03 + 9.3;
            amp *= 0.5;
        }
        return sum / norm;
    }

    double fbm2(long seed, double x, double z, int octaves) {
        return fbm3(seed, x, 0.5, z, octaves);
    }

    // ------------------------------------------------------------------------------------------- field reads ---

    /** One column of the layer map: low slab (0 to 3) and mid slab (4 to 7), as base, top, cover, type. */
    static final class Column {
        final double[] v = new double[8];
        /** Game mode: the deck's window fade at this column (1 in reference mode, 0 outside the window). */
        double edge = 1;
        /** Fractional coverage of the strongest sample, independent of its voxel shape. */
        double coverage = 1;
    }

    /**
     * The continuous fade at the window edge, measured from the outer texel boundary.
     */
    static double windowFade(double tx, double tz) {
        double half = HALF / 2.0;
        double e = Math.max(Math.abs(tx - half), Math.abs(tz - half)) / half;
        double s = clamp01((1 - e) / WINDOW_FADE_FRACTION);
        return s * s * (3 - 2 * s);
    }

    /** The layer-map texel of world X or Z; -1 outside the 256-texel half. */
    static int texel(double origin, double world, double blocksPerTexel) {
        double t = Math.floor((world - origin) / blocksPerTexel);
        return t >= 0 && t < HALF ? (int) t : -1;
    }

    /** Reads the column at (x, z) into {@code c}. Outside the window both slabs are empty (type 0). */
    void column(double x, double z, Column c) {
        int tx = texel(cam.originX, x, cam.blocksPerTexel);
        int tz = texel(cam.originZ, z, cam.blocksPerTexel);
        if (tx < 0 || tz < 0) {
            java.util.Arrays.fill(c.v, 0);
            c.edge = 0;
            return;
        }
        double u = (x - cam.originX) / cam.blocksPerTexel, w = (z - cam.originZ) / cam.blocksPerTexel;
        if (fr.deckPage >= 0) {
            StyleCDeckBlend.column(f.layers, fr, u, w, c.v);
            c.edge = windowFade(u, w);
            return;
        }
        for (int half = 0; half < 2; half++) {
            int at = (tz * LAYER_W + half * HALF + tx) * 4;
            for (int ch = 0; ch < 4; ch++) {
                c.v[half * 4 + ch] = Float.float16ToFloat(f.layers[at + ch]);
            }
        }
        c.edge = fr.game ? windowFade(u, w) : 1;
    }

    // -------------------------------------------------------------------------------------------- density ---

    /** The reference's {@code density}: 0 is clear air, 1 a dense core, for a sample footprint {@code v} (blocks). */
    double density(double x, double y, double z, double v, Column c) {
        return density(x, y, z, v, c, true);
    }

    /**
     * {@link #density(double, double, double, double, Column)}; {@code storms} false leaves the storms out (game mode,
     * where the view ray is outside every storm's envelope, so no storm can have density there).
     */
    double density(double x, double y, double z, double v, Column c, boolean storms) {
        double rho = shapeDensity(x, y, z, v, c, storms);
        return rho * c.coverage;
    }

    /** Coverage fades continuously after the view's voxel quantizer. Light rays use the weighted density directly. */
    private double shapeDensity(double x, double y, double z, double v, Column c, boolean storms) {
        c.coverage = 1;
        if (y < fr.fieldYMin || y > fr.fieldYMax) {
            return 0;
        }
        double d = cumulusDensity(x, y, z, v);
        if (d >= 1) {
            return fr.game ? d * fr.densityScale : d;
        }
        column(x, z, c);
        double slab = deckShape(x, y, z, v, c);
        if (storms) {
            d = Math.max(d, stormDensity(x, y, z, v));
        }
        if (slab * c.coverage > d) d = slab;
        else c.coverage = 1;
        return fr.game ? d * fr.densityScale : d;
    }

    /**
     * Coverage is the share of the view occupied by a deck. Charging it again in every voxel would
     * turn a quarter-covered sky opaque along a long ray. Spend only the share still visible, using
     * the walk's existing 1.5% termination tolerance within that share. A full sky keeps the old walk.
     */
    static double visibleShare(double tr, double coverage) {
        if (coverage >= 1) return 1;
        double left = coverage - (1 - tr);
        return left > .015 * coverage ? left / tr : 0;
    }

    /** Both slabs share one voxel. Keep the stronger weighted contribution, never a sum of coincident decks. */
    private double deckShape(double x, double y, double z, double v, Column c) {
        double best = 0;
        c.coverage = 0;
        for (int i = 4; i >= 0; i -= 4) {
            if (c.v[i + 3] != TYPE_DECK) continue;
            double weight = clamp01(c.v[i + 2]) * c.edge;
            double shape = deckDensity(c.v[i], c.v[i + 1], i == 4 ? fr.deckSeedMid : fr.deckSeedLow, x, y, z, v);
            if (shape * weight > best * c.coverage) {
                best = shape;
                c.coverage = weight;
            }
        }
        return best;
    }

    /** The 3 by 3 record cells around the point (the reference's {@code cumulusDensity}). */
    double cumulusDensity(double x, double y, double z, double v) {
        SoftCloudRecords.Grid g = f.records;
        double gox = g.originX + fr.recordShiftX;
        double goz = g.originZ + fr.recordShiftZ;
        int ix0 = (int) Math.floor((x - gox) / g.cell);
        int iz0 = (int) Math.floor((z - goz) / g.cell);
        double best = 0;
        for (int dz = -1; dz <= 1; dz++) {
            int iz = iz0 + dz;
            if (iz < 0 || iz >= g.side) {
                continue;
            }
            for (int dx = -1; dx <= 1; dx++) {
                int ix = ix0 + dx;
                if (ix < 0 || ix >= g.side) {
                    continue;
                }
                int at = ((iz * g.side + ix) * REC) * 4;
                if (!(g.data[at + 2] > 0)) {
                    continue;
                }
                best = Math.max(best, puffDensity(g.data, at, gox, goz, fr.driftX, fr.driftZ, x, y, z, v));
            }
        }
        return best;
    }

    /**
     * The reference's {@code puffDensity} for the record at float index {@code at} of {@code data}, whose centre is
     * relative to ({@code ox}, {@code oz}); the noise is sampled at the point minus ({@code nx}, {@code nz}).
     */
    double puffDensity(float[] data, int at, double ox, double oz, double nx, double nz, double x, double y, double z,
                       double v) {
        return puffDensity(data, at, ox, oz, nx, nz, x, y, z, v, true);
    }

    private double puffDensity(float[] data, int at, double ox, double oz, double nx, double nz, double x, double y,
                               double z, double v, boolean fair) {
        double cx = ox + data[at];
        double cz = oz + data[at + 1];
        double radius = data[at + 2];
        double height = data[at + 3];
        double base = data[at + 4];
        double layerTop = data[at + 5];
        double fade = SoftCloudRecords.fadeOf(data[at + 7]);
        if (!(fade > 0)) {
            return 0;
        }
        if (y < base || y > layerTop + 2) {
            return 0;
        }
        if (y > base + height + v) {
            return 0;
        }
        double dx = x - cx;
        double dz = z - cz;
        double reach = data[at + 6] + v;
        if (dx * dx + dz * dz > reach * reach) {
            return 0;
        }
        int n = (int) data[at + 7];
        double s = -1e9;
        for (int j = 0; j < n; j++) {
            double px;
            double pz;
            double pr;
            double top;
            if (j == 0) {
                px = 0;
                pz = 0;
                pr = 0.66 * radius;
                top = 0.80 * height;
            } else {
                int p = at + (SoftCloudRecords.T_PUFF + j - 1) * 4;
                px = data[p];
                pz = data[p + 1];
                pr = data[p + 2];
                top = data[p + 3];
            }
            double lift = SoftCloudRecords.lift(j);
            double pyc = base + top * lift;
            double ph = top * (1 - lift);
            double ex = dx - px;
            double ez = dz - pz;
            double ey = (y - pyc) / ph;
            double q = 1 - ((ex * ex + ez * ez) / (pr * pr) + ey * ey);
            if (q > s) {
                s = q;
            }
        }
        if (s < -0.9) {
            return 0;
        }
        long seed = SoftNoise64.fromChunks16(data[at + 8], data[at + 9], data[at + 10], data[at + 11]);
        double hf = (y - base) / height;
        double lambda = 0.36 * radius;
        double w = 0.30 + 0.70 * Math.min(1, hf * 1.8);
        double b;
        if (fr.game) {
            // Game mode: the noise is the cloud's own, relative to its centre and base, so it moves and grows with it.
            b = billow(seed, dx / lambda, (y - base) / (0.85 * lambda), dz / lambda, 3, 1.5 * v / lambda);
        } else {
            b = billow(seed, (x - nx) / lambda, y / (0.85 * lambda), (z - nz) / lambda, 3, 1.5 * v / lambda);
        }
        s += 1.25 * (b - 0.58) * w;
        double soft = 0.16 + 1.2 * v / radius;
        double rho = clamp01(s / soft);
        // Match puff_density's shallow roll inside the clearance envelope. Storm flanks keep their own base.
        if (fair && fr.game && hf < 0.14) {
            double roll = Math.min(12.0, Math.min(0.14 * height, 0.12 * radius));
            double rim = clamp01(1.0 - 1.25 * s);
            double lip = 0.60 * rim * rim + 0.12 * clamp01(1.0 - b);
            rho *= smoothstep(lip, lip + 0.28, (y - base) / roll);
        }
        if (v > radius) {
            rho *= Math.min(1, 1.6 * radius * radius / (v * v));
        }
        return rho * fade;
    }

    /** The reference's {@code deckDensity}: one deck slab with a ragged, mottled base, a rolling top and scud. */
    double deckDensity(double base, double top, long seed, double x, double y, double z, double v) {
        if (y < base - 40 || y > top + 12) {
            return 0;
        }
        if (fr.game) {
            return deckDensityGame(base, top, seed, x, y, z, v);
        }
        double broad = fbm2(seed, x / 420, z / 420, 3) - 0.5;
        double lump = fbm2(seed ^ 0x77L, x / 90, z / 90, 2) - 0.5;
        double lumpAmp = Math.min(1, 90 / (1.5 * v));
        double baseHere = base - 14 * broad - 7 * lump * lumpAmp;
        double topHere = top + 8 * (fbm2(seed ^ 0x99L, x / 600, z / 600, 2) - 0.5);
        double d = 0;
        if (y >= baseHere && y <= topHere) {
            double into = Math.min(y - baseHere, topHere - y);
            d = clamp01(0.45 + into / Math.max(6, v));
        }
        if (y < baseHere && y > baseHere - 36) {
            double amp = Math.min(1, 45 / (1.5 * v));
            if (amp > 0.1) {
                double n = fbm3(seed ^ 0x5C0DL, x / 45, y / 18, z / 45, 2);
                double depthBelow = (baseHere - y) / 36;
                double s = (n - 0.60 - 0.25 * depthBelow) * 5 * amp;
                d = Math.max(d, clamp01(s));
            }
        }
        return d;
    }

    /**
     * CR18 game mode's deck: the reference's {@link #deckDensity} on noise that is exactly periodic in X and Z on
     * {@link #DECK_PERIOD} blocks, so the mid drift can be uploaded wrapped without the texture ever re-rolling. The
     * noise point is the point in the camera frame plus the uploaded shift ({@link Frame#driftX}: the frame offset minus
     * the mid drift, wrapped on the period, plus one period; the shader's {@code p.xz + DriftAndTier.xy}), which is the
     * world point minus the drift modulo the period. Every fbm has lacunarity exactly 2 (the reference's is 2.03), and the
     * lattice of an octave of wavelength {@code w} wraps every {@code DECK_PERIOD / w} cells, an integer for every deck
     * wavelength (420, 210, 105; 90, 45; 600, 300; 45, 22.5).
     */
    double deckDensityGame(double base, double top, long seed, double x, double y, double z, double v) {
        return deckDensityAt(base, top, seed, x - frameOffset(cam.x) + fr.driftX, y, z - frameOffset(cam.z) + fr.driftZ, v);
    }

    /** {@link #deckDensityGame} at noise coordinates ({@code px}, {@code pz}): the camera-frame point plus the shift. */
    double deckDensityAt(double base, double top, long seed, double px, double y, double pz, double v) {
        double broad = deckFbm(seed, px / 420, 0.5, pz / 420, 3, DECK_PERIOD / 420) - 0.5;
        double lump = deckFbm(seed ^ 0x77L, px / 90, 0.5, pz / 90, 2, DECK_PERIOD / 90) - 0.5;
        double lumpAmp = Math.min(1, 90 / (1.5 * v));
        double baseHere = base - 14 * broad - 7 * lump * lumpAmp;
        double topHere = top + 8 * (deckFbm(seed ^ 0x99L, px / 600, 0.5, pz / 600, 2, DECK_PERIOD / 600) - 0.5);
        double d = 0;
        if (y >= baseHere && y <= topHere) {
            double into = Math.min(y - baseHere, topHere - y);
            d = clamp01(0.45 + into / Math.max(6, v));
        }
        if (y < baseHere && y > baseHere - 36) {
            double amp = Math.min(1, 45 / (1.5 * v));
            if (amp > 0.1) {
                double n = deckFbm(seed ^ 0x5C0DL, px / 45, y / 18, pz / 45, 2, DECK_PERIOD / 45);
                double depthBelow = (baseHere - y) / 36;
                double s = (n - 0.60 - 0.25 * depthBelow) * 5 * amp;
                d = Math.max(d, clamp01(s));
            }
        }
        return d;
    }

    /** CR18: the period (blocks) of the game mode's deck noise in X and Z: 5 · 12,600, a multiple of every deck wavelength. */
    public static final double DECK_PERIOD = 63_000;
    /** The camera frame's modulus (the shader's CameraPos frame, CloudMarchUniform.PRECISION). */
    public static final double FRAME = 65_536;

    /** The camera frame's offset of a coordinate: floored to a multiple of {@link #FRAME} (0 when not finite). */
    public static double frameOffset(double world) {
        return Double.isFinite(world) ? Math.floor(world / FRAME) * FRAME : 0;
    }

    /**
     * The game mode deck's fbm (the shader's {@code deck_fbm}): the reference's fbm3 with lacunarity 2 and its X and Z
     * lattice wrapped every {@code period} cells at octave 0 (doubling per octave), so it repeats exactly every
     * {@code period} units of {@code x} and {@code z}.
     */
    double deckFbm(long seed, double x, double y, double z, int octaves, double period) {
        double sum = 0;
        double amp = 0.5;
        double norm = 0;
        for (int o = 0; o < octaves; o++) {
            sum += amp * wrappedNoise(seed + o * SoftNoise64.FBM_STEP, x, y, z, period);
            norm += amp;
            x = x * 2 + 17.1;
            y = y * 2 + 3.7;
            z = z * 2 + 9.3;
            period *= 2;
            amp *= 0.5;
        }
        return sum / norm;
    }

    /** {@link #noise} with the X and Z lattice wrapped every {@code period} cells (an integer). */
    double wrappedNoise(long seed, double x, double y, double z, double period) {
        if (fr.noiseMode == NOISE_ATLAS && f.noise != null) {
            // The atlas is nearest-texel per lattice cell: wrapping the coordinate wraps the cells.
            return noise(seed, wrapCell(x, period), y, wrapCell(z, period));
        }
        double fx0 = Math.floor(x);
        double fy0 = Math.floor(y);
        double fz0 = Math.floor(z);
        int ix0 = (int) wrapCell(fx0, period);
        int ix1 = (int) wrapCell(fx0 + 1, period);
        int iy = (int) fy0;
        int iz0 = (int) wrapCell(fz0, period);
        int iz1 = (int) wrapCell(fz0 + 1, period);
        double fx = SoftNoise64.fade(x - fx0);
        double fy = SoftNoise64.fade(y - fy0);
        double fz = SoftNoise64.fade(z - fz0);
        double c000 = SoftNoise64.lattice(seed, ix0, iy, iz0);
        double c100 = SoftNoise64.lattice(seed, ix1, iy, iz0);
        double c010 = SoftNoise64.lattice(seed, ix0, iy + 1, iz0);
        double c110 = SoftNoise64.lattice(seed, ix1, iy + 1, iz0);
        double c001 = SoftNoise64.lattice(seed, ix0, iy, iz1);
        double c101 = SoftNoise64.lattice(seed, ix1, iy, iz1);
        double c011 = SoftNoise64.lattice(seed, ix0, iy + 1, iz1);
        double c111 = SoftNoise64.lattice(seed, ix1, iy + 1, iz1);
        double x00 = c000 + (c100 - c000) * fx;
        double x10 = c010 + (c110 - c010) * fx;
        double x01 = c001 + (c101 - c001) * fx;
        double x11 = c011 + (c111 - c011) * fx;
        double y0 = x00 + (x10 - x00) * fy;
        double y1 = x01 + (x11 - x01) * fy;
        return y0 + (y1 - y0) * fz;
    }

    /**
     * {@code c} modulo {@code period}, in [0, period): {@code c - period · floor((c + 0.5) / period)} for a whole
     * {@code c} (the shader's form, exact in float), and the same for a fractional coordinate.
     */
    static double wrapCell(double c, double period) {
        double k = Math.floor((c + 0.5) / period);
        double w = c - period * k;
        return w < 0 ? w + period : w;
    }

    /** Every used storm slot: the reference's {@code stormDensity} (bubble tower, anvil, flanking line). */
    double stormDensity(double x, double yr, double z, double v) {
        double best = 0;
        for (int slot = 0; slot < BUBBLE_SLOTS; slot++) {
            int row = slot * SoftStormPack.ROW_TEXELS * 4;
            double exag = f.storms[row + 3];
            if (!(exag >= 1)) {
                continue;
            }
            best = Math.max(best, oneStorm(slot, row, x, yr, z, v));
            if (best >= 1) {
                return best;
            }
        }
        return best;
    }

    private double oneStorm(int slot, int row, double x, double yr, double z, double v) {
        return Math.max(stormTower(slot, row, x, yr, z, v), stormAnvil(slot, row, x, yr, z, v));
    }

    /**
     * The storm's stepped fade (game mode: {@code 1 - hidden / 3}; 1 in reference mode) and its noise frame; 0 fade means
     * the storm is not drawn.
     */
    private double stormFade(int row) {
        return fr.game ? 1 - f.storms[row + SoftStormPack.T_SHAFT * 4 + 6] / 3.0 : 1;
    }

    /**
     * Whether a point can be inside storm {@code row}'s drawn column at all (the reference's early gates: between the
     * base and the drawn top plus the footprint, within the far reach); NaN when not, else the unstretched height.
     */
    private double stormHeight(int row, double x, double yr, double z, double v) {
        float[] s = f.storms;
        double cx = s[row];
        double cz = s[row + 1];
        double baseY = s[row + 2];
        double exag = s[row + 3];
        double topY = s[row + 4];
        double reach = s[row + 8];
        double towerR = s[row + 9];
        double hs = s[row + 10];
        double y = exag == 1 ? yr : baseY + (yr - baseY) / exag;
        if (y < baseY || y > topY + v) {
            return Double.NaN;
        }
        double dx = x - cx;
        double dz = z - cz;
        double far = Math.max(reach, 4 * towerR * hs) + towerR * 1.6 * hs + v;
        if (dx * dx + dz * dz > far * far) {
            return Double.NaN;
        }
        return y;
    }

    /** A tapered wall under an observed tornado. It narrows at the axis and joins the cloud
     * toward the parent updraft. Noise stays in storm coordinates as the camera recentres. */
    private double wall(int row, double dx, double dy, double dz, double v) {
        float[] s = f.storms;
        int tier = row + SoftStormPack.T_TIER * 4;
        double drop = s[tier + 2], r = s[tier + 3];
        if (!(drop > 0 && r > 0) || Math.abs(dy) >= drop) return 0;
        double ax = s[row + 14], az = s[row + 15];
        double u = clamp01((dx * ax + dz * az) / Math.max(1, ax * ax + az * az));
        double x = dx - ax * u, z = dz - az * u;
        double half = r * (1 - .70 * u * (1.5 - u));
        double h = (dy / drop + .72 * u * u * u - .64) * 1.24;
        double q = (x * x + z * z) / (half * half) + h * h;
        if (q >= 1.3) return 0;
        long seed = (long) s[row + SoftStormPack.T_SHAFT * 4 + 7];
        double n = fbm2(seed, dx / (.6 * r), dz / (.6 * r), 2);
        return clamp01((1.0 - q + .6 * (n - .5)) / (.36 + v / r)) * Math.min(1, drop / v)
                * clamp01(5 * (1 - Math.abs(dy) / drop));
    }

    /** The storm's tower part: the bubble tower and the flanking line, times its fade (the reference's stormDensity). */
    double stormTower(int slot, int row, double x, double yr, double z, double v) {
        float[] s = f.storms;
        double fade = stormFade(row);
        if (!(fade > 0)) {
            return 0;
        }
        double y = stormHeight(row, x, yr, z, v);
        double cx = s[row];
        double cz = s[row + 1];
        double baseY = s[row + 2];
        double lower = fr.game ? wall(row, x - cx, yr - baseY, z - cz, v) : 0;
        if (Double.isNaN(y)) return lower * fade;
        double topY = s[row + 4];
        double towerR = s[row + 9];
        double hs = s[row + 10];
        int flanks = (int) s[row + 11];
        int shaft = row + SoftStormPack.T_SHAFT * 4;
        long towerSeed = fr.game ? ((long) s[shaft + 7]) ^ SoftStormPack.SEED_TOWER : SoftStormPack.SEED_TOWER;
        double nox = fr.game ? cx : 0;
        double noz = fr.game ? cz : 0;
        double noy = fr.game ? baseY : 0;
        double dx = x - cx;
        double dz = z - cz;
        double depth = topY - baseY;
        double hf = (y - baseY) / depth;
        double dl = Math.hypot(dx, dz);
        double best = lower;
        if (dl < (3.2 * towerR + v) * hs) {
            double sT = bubbles(slot, cx + dx / hs, yr, cz + dz / hs);
            if (sT > -0.9) {
                double lambda = 0.40 * towerR;
                double wgt = 0.40 + 0.60 * Math.min(1, hf * 4);
                double b = billow(towerSeed, (x - nox) / lambda, (yr - noy) / (0.8 * lambda), (z - noz) / lambda, 3,
                        1.5 * v / lambda);
                sT += 0.8 * (b - 0.58) * wgt;
                best = Math.max(best, clamp01(sT / (0.16 + 1.2 * v / towerR)));
            }
        }
        for (int k = 0; k < Math.min(SoftStormPack.FLANKS, flanks); k++) {
            int at = row + (SoftStormPack.T_FLANK + k * REC) * 4;
            if (s[at + 2] > 0) {
                best = Math.max(best, puffDensity(s, at, cx, cz, 0, 0, x, y, z, v, false));
            }
        }
        return best * fade;
    }

    /** The storm's anvil, times its fade (the reference's stormDensity). */
    double stormAnvil(int slot, int row, double x, double yr, double z, double v) {
        float[] s = f.storms;
        double fade = stormFade(row);
        if (!(fade > 0)) {
            return 0;
        }
        double y = stormHeight(row, x, yr, z, v);
        if (Double.isNaN(y)) {
            return 0;
        }
        double cx = s[row];
        double cz = s[row + 1];
        double topY = s[row + 4];
        double anvilBase = s[row + 5];
        double overshoot = s[row + 7];
        double reach = s[row + 8];
        double towerR = s[row + 9];
        double hs = s[row + 10];
        double ax = s[row + 12];
        double az = s[row + 13];
        double nox = fr.game ? cx : 0;
        double noz = fr.game ? cz : 0;
        double noy = fr.game ? s[row + 2] : 0;
        double dx = x - cx;
        double dz = z - cz;
        double aTop = topY - overshoot;
        if (!(y >= anvilBase - 30 && y <= aTop + v)) {
            return 0;
        }
        double u = dx * ax + dz * az;
        double w = -dx * az + dz * ax;
        double back = 1.6 * towerR * hs;
        double spread = fr.game ? clamp01(reach / back) : 1;
        if (!(spread > 0)) return 0;
        double front = Math.max(reach, back);
        double fu = u >= 0 ? u / front : -u / back;
        double hw = 1.5 * towerR * hs + 0.48 * Math.max(0, u);
        double g = Math.abs(w) / hw;
        double fp = 1 - Math.cbrt(fu * fu * fu + g * g * g);
        double uf = clamp01(u / front);
        double thick = aTop - anvilBase;
        double bottom = anvilBase + thick * 0.55 * uf;
        double ampM = Math.min(1, 0.25 * towerR / (1.5 * v));
        double sag = ampM * (1 - uf) * 22
                * Math.max(0, fbm2(SoftStormPack.SEED_SAG, (x - nox) / (0.22 * towerR), (z - noz) / (0.22 * towerR), 2)
                - 0.45);
        bottom -= sag;
        double sv = Math.min(y - bottom, aTop - y) / Math.max(4, Math.max(v * 0.5, thick * 0.18));
        double lambda = 0.5 * towerR;
        double amp = Math.min(1, lambda / (1.5 * v));
        double n = fbm3(SoftStormPack.SEED_STREAK, u / (3 * lambda), (yr - noy) / (0.12 * lambda), w / lambda, 2) - 0.5;
        double sa = Math.min(fp * 3.2, sv) + 0.6 * amp * n;
        double rho = clamp01(sa / (0.2 + 0.8 * v / towerR)) * (0.5 - 0.25 * uf);
        return rho * fade * spread;
    }

    /** The reference's {@code Storm.bubbles}: the largest ellipsoid value of slot {@code slot}'s bubbles at a point. */
    double bubbles(int slot, double x, double y, double z) {
        double best = -1e9;
        for (int k = 0; k < BUBBLES; k++) {
            int at = (slot * BUBBLE_ROW + 1 + 2 * k) * 4;
            double r0 = f.bubbles[at + 3];
            if (!(r0 > 0)) {
                break;
            }
            double halfH = f.bubbles[at + 4];
            double dx = x - f.bubbles[at];
            double dz = z - f.bubbles[at + 2];
            double dy = (y - f.bubbles[at + 1]) / halfH;
            double q = 1 - ((dx * dx + dz * dz) / (r0 * r0) + dy * dy);
            if (q > best) {
                best = q;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------------------ CR18 per-object tiers ---

    /**
     * What the view march samples at one walk voxel in game mode: the density, and the voxel of the object that gave it
     * (its width and centre: the record's or storm part's own tier voxel, or the walk's voxel for decks), which the shading
     * uses so one object voxel is one flat colour and one opacity however many walk voxels it holds.
     */
    static final class Sample {
        double rho, width, x, y, z, coverage;

        void set(double rho, double width, double x, double y, double z) {
            this.rho = rho;
            coverage = 1;
            this.width = width;
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    /** One part of the field sampled at a point with a footprint (a record, a storm's tower or anvil). */
    interface Part {
        double at(double x, double y, double z, double v);
    }

    /**
     * The centre of the voxel of width {@code w} (and height {@code w / 2}) holding a point, on the walk's grid: the
     * anchor's frame (multiples of 128 and 64, so every width nests in the coarser ones).
     */
    double snap(double p, double anchor, double w) {
        return anchor + (Math.floor((p - anchor) / w) + 0.5) * w;
    }

    /**
     * Samples {@code part} at walk voxel ({@code x, y, z}) of width {@code v} on its own tier ({@code code},
     * {@link StyleCTiers}): at the centre of its voxel of width {@code max(tier, v)} with that footprint, so every walk
     * voxel inside one of the object's voxels reads the same value; during a hand-over, the old and the new voxelisations
     * weighted 2/3 and 1/3, then 1/3 and 2/3. Code 0 samples the walk's own voxel (CR17's rule). Writes the density and the
     * dominant voxelisation's width and centre into {@code out}.
     */
    void tiered(double code, double x, double y, double z, double v, Part part, Sample out) {
        double wNew = StyleCTiers.newWidth(code);
        if (!(wNew > 0)) {
            out.set(part.at(x, y, z, v), v, x, y, z);
            return;
        }
        double[] a = anchorOf(cam.x, cam.y, cam.z);
        double wn = Math.max(wNew, v);
        double nx = snap(x, a[0], wn);
        double ny = snap(y, a[1], wn * 0.5);
        double nz = snap(z, a[2], wn);
        double rn = part.at(nx, ny, nz, wn);
        int phase = StyleCTiers.phase(code);
        double wOld = StyleCTiers.oldWidth(code);
        if (phase == 0 || !(wOld > 0)) {
            out.set(rn, wn, nx, ny, nz);
            return;
        }
        double wo = Math.max(wOld, v);
        double ox = snap(x, a[0], wo);
        double oy = snap(y, a[1], wo * 0.5);
        double oz = snap(z, a[2], wo);
        double ro = part.at(ox, oy, oz, wo);
        double k = StyleCTiers.weightOld(phase);
        double rho = k * ro + (1 - k) * rn;
        if (k > 0.5) {
            out.set(rho, wo, ox, oy, oz);
        } else {
            out.set(rho, wn, nx, ny, nz);
        }
    }

    /**
     * The view march's density at walk voxel ({@code x, y, z}) of width {@code v}: in reference mode {@link #density}
     * with the walk's voxel; in game mode every record and storm part on its own tier ({@link #tiered}), the decks on the
     * walk's voxel, the strongest one's voxel kept in {@code out}.
     */
    void viewDensity(double x, double y, double z, double v, Column c, boolean storms, Sample out) {
        if (!fr.game) {
            out.set(shapeDensity(x, y, z, v, c, storms), v, x, y, z);
            out.coverage = c.coverage;
            return;
        }
        out.set(0, v, x, y, z);
        if (y < fr.fieldYMin - 64 || y > fr.fieldYMax + 64) {
            return;
        }
        Sample one = new Sample();
        SoftCloudRecords.Grid g = f.records;
        double gox = g.originX + fr.recordShiftX;
        double goz = g.originZ + fr.recordShiftZ;
        int ix0 = (int) Math.floor((x - gox) / g.cell);
        int iz0 = (int) Math.floor((z - goz) / g.cell);
        for (int dz = -1; dz <= 1; dz++) {
            int iz = iz0 + dz;
            if (iz < 0 || iz >= g.side) {
                continue;
            }
            for (int dx = -1; dx <= 1; dx++) {
                int ix = ix0 + dx;
                if (ix < 0 || ix >= g.side) {
                    continue;
                }
                int at = ((iz * g.side + ix) * REC) * 4;
                if (!(g.data[at + 2] > 0)) {
                    continue;
                }
                tiered(StyleCTiers.recordCode(g.data[at + 5]), x, y, z, v,
                        (px, py, pz, w) -> py < fr.fieldYMin || py > fr.fieldYMax ? 0
                                : puffDensity(g.data, at, gox, goz, fr.driftX, fr.driftZ, px, py, pz, w), one);
                keep(one, out);
            }
        }
        if (!(out.rho >= 1) && y >= fr.fieldYMin && y <= fr.fieldYMax) {
            column(x, z, c);
            double d = deckShape(x, y, z, v, c);
            if (d * c.coverage > out.rho) {
                out.set(d, v, x, y, z);
                out.coverage = c.coverage;
            }
        }
        if (storms && !(out.rho * out.coverage >= 1)) {
            for (int slot = 0; slot < BUBBLE_SLOTS; slot++) {
                int row = slot * SoftStormPack.ROW_TEXELS * 4;
                if (!(f.storms[row + 3] >= 1)) {
                    continue;
                }
                int tier = row + SoftStormPack.T_TIER * 4;
                int sl = slot;
                tiered(f.storms[tier], x, y, z, v, (px, py, pz, w) -> py < fr.fieldYMin || py > fr.fieldYMax ? 0
                        : stormTower(sl, row, px, py, pz, w), one);
                keep(one, out);
                tiered(f.storms[tier + 1], x, y, z, v, (px, py, pz, w) -> py < fr.fieldYMin || py > fr.fieldYMax ? 0
                        : stormAnvil(sl, row, px, py, pz, w), one);
                keep(one, out);
                if (out.rho * out.coverage >= 1) {
                    break;
                }
            }
        }
        out.rho *= fr.densityScale;
    }

    /** Keeps the stronger of two samples in {@code out}. */
    private static void keep(Sample one, Sample out) {
        if (one.rho > out.rho * out.coverage) {
            out.set(one.rho, one.width, one.x, one.y, one.z);
        }
    }

    /**
     * The opacity a walk voxel of width {@code v} takes from an object voxel of width {@code w} whose own opacity is
     * {@code a}: {@code 1 - (1 - a)^(v / w)}, so the walk voxels a ray crosses inside the object voxel along an axis add
     * up to its opacity; {@code a} itself when the widths are equal (always in reference mode).
     */
    static double subAlpha(double a, double v, double w) {
        if (!(w > v)) {
            return a;
        }
        return 1 - Math.pow(1 - a, v / w);
    }

    // ------------------------------------------------------------------------------------------- lighting ---

    /** The reference's {@code tauAlong}: optical depth from a point along a direction, inside the field's slab. */
    double tauAlong(double px, double py, double pz, double dx, double dy, double dz, double v0, int maxSteps) {
        Column c = new Column();
        double t0 = 0;
        double t1 = LIGHT_T_MAX;
        double lo = fr.fieldYMin;
        double hi = fr.fieldYMax;
        if (dy > 1e-4) {
            t0 = Math.max(0, (lo - py) / dy);
            t1 = Math.min(t1, (hi - py) / dy);
        } else if (dy < -1e-4) {
            t0 = Math.max(0, (hi - py) / dy);
            t1 = Math.min(t1, (lo - py) / dy);
        } else if (py < lo || py > hi) {
            return 0;
        }
        if (t1 <= t0) {
            return 0;
        }
        double tau = 0;
        double step = Math.max(v0 * 0.6, (t1 - t0) / 60);
        double t = t0 + step * 0.5;
        int n = 0;
        while (t < t1 && n < maxSteps) {
            double v = Math.max(v0, step);
            double rho = density(px + dx * t, py + dy * t, pz + dz * t, v, c);
            tau += SIGMA_LIGHT * rho * step;
            if (tau > 30) {
                return tau;
            }
            t += step;
            step *= 1.28;
            n++;
        }
        return tau;
    }

    /** Henyey-Greenstein phase relative to isotropic. */
    static double hgNorm(double cosT, double g) {
        double den = 1 + g * g - 2 * g * cosT;
        return (1 - g * g) / (den * Math.sqrt(den));
    }

    /** Quantised opacity: 0, 1/3, 2/3 or 1. */
    static double quantAlpha(double a) {
        if (a < 0.10) {
            return 0;
        }
        if (a < 0.42) {
            return 1.0 / 3;
        }
        if (a < 0.78) {
            return 2.0 / 3;
        }
        return 1;
    }

    /** The reference's {@code sky}: the sky colour in a direction (no sun disc, moon or stars), the haze target. */
    void sky(double dx, double dy, double dz, double[] out) {
        double e = Math.asin(Math.max(-1, Math.min(1, dy)));
        double t = e > 0 ? 1 - Math.exp(-e / 0.30) : 0;
        for (int i = 0; i < 3; i++) {
            out[i] = fr.skyHorizon[i] + (fr.skyZenith[i] - fr.skyHorizon[i]) * t;
        }
        if (e < 0) {
            double k = 1 - 0.18 * Math.min(1, -e / 0.4);
            out[0] *= k;
            out[1] *= k;
            out[2] *= k;
        }
        if (!fr.lightIsSun) {
            double c = Math.max(-1, Math.min(1, -(dx * sunX + dy * sunY + dz * sunZ)));
            double ang = Math.acos(c);
            double g = 0.050 * Math.exp(-ang / 0.16) + 0.012 * Math.exp(-ang / 0.7);
            out[0] += 0.55 * g;
            out[1] += 0.66 * g;
            out[2] += 0.95 * g;
        }
        if (fr.glowAlpha > 0) {
            double sunAz = Math.atan2(sunZ, sunX);
            double az = Math.atan2(dz, dx);
            double daz = Math.abs(Math.IEEEremainder(az - sunAz, Math.PI * 2));
            double wgt = fr.glowAlpha * Math.exp(-sq(daz / 0.95)) * Math.exp(-Math.max(0, e) / 0.32) * (e < -0.05 ? 0.4 : 1);
            for (int i = 0; i < 3; i++) {
                out[i] = out[i] * (1 - wgt) + fr.glowColour[i] * wgt;
            }
        }
    }

    /**
     * Shades one voxel the reference's way ({@code shadeVoxel}, cloud branch): returns {r, g, b, alpha} in linear light,
     * or null when the quantised opacity is 0. {@code skyHere} is the sky colour of the ray direction.
     */
    double[] shade(double cx, double cy, double cz, double v, double rho, int faceAxis, int faceSign,
                   double dx, double dy, double dz, double[] skyHere) {
        double alpha = quantAlpha(1 - Math.exp(-SIGMA_VIEW * rho * v * 0.75));
        if (alpha <= 0) {
            return null;
        }
        double lx = fr.lightX;
        double ly = fr.lightY;
        double lz = fr.lightZ;
        double lf = Math.max(3 * v, 20);
        double tauS = tauAlong(cx, cy, cz, lx, ly, lz, lf, LIGHT_STEPS_SUN);
        double tauU = tauAlong(cx, cy, cz, 0, 1, 0, lf, LIGHT_STEPS_UP);
        double cosT = dx * lx + dy * ly + dz * lz;
        double hg = 0.62 * hgNorm(cosT, 0.62) + 0.38 * hgNorm(cosT, -0.22);
        double single = Math.exp(-tauS) * hg;
        double leak = (0.50 * Math.exp(-0.22 * tauS) + 0.12 / (1 + 0.10 * tauS)) * (0.8 + 0.2 * Math.min(hg, 2));
        double nx = faceAxis == 0 ? faceSign : 0;
        double ny = faceAxis == 1 ? faceSign : 0;
        double nz = faceAxis == 2 ? faceSign : 0;
        double ndl = nx * lx + ny * ly + nz * lz;
        double faceL = 0.50 + 0.50 * Math.max(0, ndl);
        double faceA = ny > 0 ? 1.0 : (ny < 0 ? 0.70 : (nx != 0 ? 0.90 : 0.80));
        double open = ny > 0 ? 1.0 : (ny < 0 ? 0.25 : 0.75);
        double tUp = 1 / (1 + 0.18 * tauU);
        double up = Math.max(0, ly);
        double[] col = new double[3];
        for (int i = 0; i < 3; i++) {
            double direct = fr.lightColour[i] * single * faceL;
            double diffuseLight = fr.lightColour[i] * leak * (0.8 + 0.2 * faceA);
            double sky = skyAmbient[i] * open * faceA * (0.35 + 0.65 * tUp);
            double groundIrr = (fr.lightColour[i] * up * 0.75 * (1 - 0.85 * fr.groundShade) + skyAmbient[i]) * GROUND_ALBEDO[i];
            double bounce = groundIrr * (ny < 0 ? 0.55 : 0.15);
            col[i] = 0.96 * (direct + diffuseLight + sky + bounce);
        }
        double ox = cx - cam.x;
        double oy = cy - cam.y;
        double oz = cz - cam.z;
        double haze = cloudHaze(oy, Math.sqrt(ox * ox + oy * oy + oz * oz));
        for (int i = 0; i < 3; i++) {
            col[i] = col[i] * (1 - haze) + skyHere[i] * haze;
        }
        band(col, fr.bands);
        return new double[]{col[0], col[1], col[2], alpha};
    }

    /**
     * The shared include's {@code cloud_haze}: exponential aerial haze along the sight line (the reference's
     * {@code hazeTau} in closed form), floored by the whiteout, then snapped to {@code 1 / max(hazeQuantum, 1e-3)} steps.
     */
    double cloudHaze(double offsetY, double distance) {
        double hHeight = Math.max(fr.hazeHeight, 1.0);
        double y0 = fr.hazeCameraY - fr.hazeGroundY;
        double y1 = y0 + offsetY;
        double dy = y1 - y0;
        double rho0 = Math.exp(-Math.max(y0, 0) / hHeight);
        double meanRho = Math.abs(dy) < 1.0 ? rho0
                : hHeight * (Math.exp(-Math.max(y0, 0) / hHeight) - Math.exp(-Math.max(y1, 0) / hHeight)) / dy;
        double haze = 1 - Math.exp(-distance * meanRho * fr.hazeInvLength);
        haze = Math.max(haze, fr.whiteout);
        double steps = 1.0 / Math.max(fr.hazeQuantum, 1e-3);
        return Math.floor(haze * steps + 0.5) / steps;
    }

    /** Luminance bands in display space, hue kept: the shader's {@code cloud_band}. */
    static void band(double[] c, double bands) {
        double y = 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
        if (y <= 1e-6) {
            return;
        }
        double g = Math.pow(y, 1 / 2.2);
        double gq = (Math.floor(g * bands) + 0.5) / bands;
        double k = Math.pow(gq / g, 2.2);
        c[0] *= k;
        c[1] *= k;
        c[2] *= k;
    }

    // ---------------------------------------------------------------------------------------------- march ---

    /** Voxel width at a ray distance: 4 blocks to 600, doubling each time the distance doubles, up to 128. */
    static double voxelSize(double dist) {
        double v = 4;
        double d = 600;
        while (dist > d && v < 128) {
            v *= 2;
            d *= 2;
        }
        return v;
    }

    /** Horizontal anchor step of the march's camera-local frame: the largest voxel width ({@link #voxelSize} cap). */
    public static final double ANCHOR_STEP_XZ = 128;
    /** Vertical anchor step: the largest voxel height (half the largest width). */
    public static final double ANCHOR_STEP_Y = 64;

    /**
     * The march's anchor for a camera at ({@code x}, {@code y}, {@code z}): the camera floored to multiples of
     * {@link #ANCHOR_STEP_XZ} horizontally and {@link #ANCHOR_STEP_Y} vertically, in double precision. Both divide
     * every voxel size, so voxel boundaries stay world-aligned. The shader never builds a voxel index from raw world
     * coordinates (in floats the walk revisits voxels once the camera is a few thousand blocks from the origin): it
     * walks in the frame {@code world - anchor} and uses {@code anchor + local centre} only for density and shading.
     * A non-finite input gives 0 for that axis.
     */
    public static double[] anchorOf(double x, double y, double z) {
        return new double[]{
            Double.isFinite(x) ? Math.floor(x / ANCHOR_STEP_XZ) * ANCHOR_STEP_XZ : 0,
            Double.isFinite(y) ? Math.floor(y / ANCHOR_STEP_Y) * ANCHOR_STEP_Y : 0,
            Double.isFinite(z) ? Math.floor(z / ANCHOR_STEP_XZ) * ANCHOR_STEP_XZ : 0};
    }

    /**
     * The reference's front-to-back {@code march} of one ray, from the field's lowest point to its top. Accumulates
     * premultiplied linear colour into {@code acc}, writes the first opaque distance into {@code hit[0]} (0 if none),
     * and returns the remaining transmittance.
     */
    double march(double dx, double dy, double dz, double[] acc, double[] hit) {
        // The test hooks describe this ray even when it returns early (no slab crossing): no steps, not filled.
        lastSteps = 0;
        capFilled = false;
        Column c = new Column();
        // The voxel walk runs in a camera-local frame (the shader's AnchorPos and CameraLocal): the anchor is a multiple of
        // the largest voxel (128 wide, 64 high), so the grid stays world-aligned, and the camera relative to it is exact.
        // Only the density and the shading see world-space voxel centres (anchor + local centre).
        double[] anchor = anchorOf(cam.x, cam.y, cam.z);
        double ox = cam.x - anchor[0];
        double oy = cam.y - anchor[1];
        double oz = cam.z - anchor[2];
        double lo = fr.slabLowest;
        double hi = fr.fieldYMax;
        double t0;
        double t1;
        if (dy > 1e-6) {
            t0 = Math.max(0, (lo - cam.y) / dy);
            t1 = (hi - cam.y) / dy;
        } else if (dy < -1e-6) {
            t0 = Math.max(0, (hi - cam.y) / dy);
            t1 = (lo - cam.y) / dy;
        } else {
            if (cam.y < lo || cam.y > hi) {
                return 1;
            }
            t0 = 0;
            t1 = MAX_DIST;
        }
        t1 = Math.min(t1, MAX_DIST);
        // The cloud distance fade: the ray stops at the fade end horizontally; each voxel's opacity follows the law below.
        double rayHorizontal = Math.hypot(dx, dz);
        if (fr.fadeEnd > 0 && rayHorizontal > 1e-5) {
            t1 = Math.min(t1, fr.fadeEnd / rayHorizontal);
        }
        if (t1 <= t0) {
            return 1;
        }
        double[] skyHere = new double[3];
        sky(dx, dy, dz, skyHere);
        int cap = Math.max(0, Math.min(MARCH_LOOP_LIMIT, fr.stepCap));
        double tr = 1;
        // The part faded to sky must not become available for deeper cloud voxels to paint again.
        double faded = 0;
        // The walk stops at 1.5% transmission. Several translucent voxels can
        // reach that limit without a single opaque hit. Track cloud light only,
        // excluding rain and the share lost to the distance fade.
        double cloudAlpha = 0, opaqueDepth = 0;
        double t = t0;
        int axis = Math.abs(dy) > 1e-6 ? 1 : 0;
        double[] last = new double[4];  // the previous step's voxel (ix, iy, iz) and its width; [3] 0 means none yet
        int steps = 0;
        // Game mode: the stretch of the ray within reach of any storm (and its rain); outside it no storm is evaluated.
        double[] env = fr.game ? stormEnvelope(dx, dy, dz) : null;
        double stormWalk = fr.game ? stormWalk() : 0;
        Sample sample = new Sample();
        lastSteps = 0;
        while (t < t1 && tr > 0.015 && steps < cap) {
            steps++;
            double v = walkWidth(t, env, dy, stormWalk);
            double vy = v * 0.5;
            double eps = 1e-4 * v;
            double px = ox + dx * (t + eps);
            double py = oy + dy * (t + eps);
            double pz = oz + dz * (t + eps);
            double ix = Math.floor(px / v);
            double iy = Math.floor(py / vy);
            double iz = Math.floor(pz / v);
            if (last[3] == v && last[0] == ix && last[1] == iy && last[2] == iz) {
                // The shader's float guard (the nudge rounded back into the voxel just left): cross the boundary the last
                // step exited through. Never taken in doubles in the local frame, kept so the two stay line for line.
                if (axis == 0) {
                    ix += dx > 0 ? 1 : -1;
                } else if (axis == 1) {
                    iy += dy > 0 ? 1 : -1;
                } else {
                    iz += dz > 0 ? 1 : -1;
                }
            }
            last[0] = ix;
            last[1] = iy;
            last[2] = iz;
            last[3] = v;
            double cx = anchor[0] + (ix + 0.5) * v;
            double cy = anchor[1] + (iy + 0.5) * vy;
            double cz = anchor[2] + (iz + 0.5) * v;
            double tx = dx > 0 ? ((ix + 1) * v - ox) / dx : (dx < 0 ? (ix * v - ox) / dx : Double.POSITIVE_INFINITY);
            double ty = dy > 0 ? ((iy + 1) * vy - oy) / dy : (dy < 0 ? (iy * vy - oy) / dy : Double.POSITIVE_INFINITY);
            double tz = dz > 0 ? ((iz + 1) * v - oz) / dz : (dz < 0 ? (iz * v - oz) / dz : Double.POSITIVE_INFINITY);
            double tExit = Math.min(tx, Math.min(ty, tz));
            int exitAxis = tExit == tx ? 0 : (tExit == ty ? 1 : 2);
            int faceSign = axis == 0 ? (dx > 0 ? -1 : 1) : (axis == 1 ? (dy > 0 ? -1 : 1) : (dz > 0 ? -1 : 1));
            boolean inStorm = inStorm(env, t);
            double fadeAt = org.realisticworldgen.client.clouds.CloudDistanceFade.opacity(
                    0.5 * (t + Math.min(tExit, t1)) * rayHorizontal, fr.fadeEnd);
            viewDensity(cx, cy, cz, v, c, inStorm, sample);
            double rho = sample.rho;
            if (visits != null) {
                visits.accept(new double[]{cx, cy, cz, v, rho * sample.coverage, sample.width, sample.x, sample.y, sample.z});
            }
            double share = visibleShare(tr, sample.coverage);
            if (rho > 0.01 && share > 0) {
                // The object's voxel: its centre and width light and haze it, and its opacity is shared out over the
                // walk voxels inside it (CR18 fix round 1: one object, one voxel size).
                double[] s = shade(sample.x, sample.y, sample.z, sample.width, rho, axis, faceSign, dx, dy, dz, skyHere);
                if (s != null) {
                    double a = subAlpha(s[3], v, sample.width) * share;
                    double visible = a * fadeAt;
                    faded += tr * (a - visible);
                    cloudAlpha += tr * visible;
                    if (cloudAlpha >= .985) opaqueDepth = Math.min(tExit, t1);
                    acc[0] += tr * visible * s[0];
                    acc[1] += tr * visible * s[1];
                    acc[2] += tr * visible * s[2];
                    if (hit[0] == 0 && visible >= 0.99) {
                        hit[0] = t;
                    }
                    tr *= 1 - a;
                }
            } else if (fr.game && fr.rain && inStorm) {
                double rr = rainDensity(cx, cy, cz, v) * fr.densityScale * fadeAt;
                if (rr > 0.01) {
                    double[] s = shadeRain(cx, cy, cz, v, rr, skyHere);
                    if (s != null) {
                        double a = s[3];
                        acc[0] += tr * a * s[0];
                        acc[1] += tr * a * s[1];
                        acc[2] += tr * a * s[2];
                        tr *= 1 - a;
                    }
                }
            }
            if (fr.game && fr.skip && !(rho > 0.01)) {
                // Both jumps cross only empty air of the cumulus and the decks from t; the farther one wins. Outside the
                // storm envelope the jump stops where it begins; inside it, short of the nearest storm part.
                double tSkip = Math.max(skipTo(t, v, dx, dz, t1), bandSkip(t, v, dy, t1));
                tSkip = inStorm ? Math.min(tSkip, stormSkip(t, v, dx, dy, dz)) : stormClamp(env, t, tSkip);
                if (tSkip > t + 2 * v) {
                    // Every voxel the ray crosses before tSkip has no density at its centre: jump, then enter the voxel
                    // that holds tSkip through the face the ray crossed last.
                    t = tSkip;
                    axis = entryAxis(t, walkWidth(t, env, dy, stormWalk), ox, oy, oz, dx, dy, dz);
                    last[3] = 0;
                    continue;
                }
            }
            axis = exitAxis;
            t = Math.max(tExit, t + eps);
        }
        lastSteps = steps;
        capFilled = false;
        if (fr.game && steps >= cap && t < t1 && tr > 0.015) {
            tr = capFill(t, dx, dy, dz, tr, acc, hit, skyHere, t1, rayHorizontal);
        }
        if (fr.game && fr.airLight) {
            double air = airLight(dx, dy, dz, hit[0] > 0 ? hit[0] : AIR_RANGE);
            acc[0] += air * fr.lightColour[0];
            acc[1] += air * fr.lightColour[1];
            acc[2] += air * fr.lightColour[2];
        }
        // Depth for the composite only. Preserve the air-light ray and direct hits.
        if (fr.game && hit[0] == 0) hit[0] = opaqueDepth;
        return Math.min(1, tr + faded);
    }

    /** Steps the last {@link #march} took (single-threaded use: tests and step statistics). */
    int lastSteps;
    /** Whether the last {@link #march} hit its step cap inside a deck and finished with the deck's colour. */
    boolean capFilled;

    /** CR18: voxels a capped ray may still probe for its deck (deck density only, nothing shaded until one is found). */
    public static final int CAP_FILL_PROBES = 64;

    /**
     * CR18: a ray that ran out of steps inside a deck's band, under a deck column, would show sky through the deck (its
     * march stopped in the deck's scud or under its ragged base). It is finished with the deck instead: the walk goes on
     * for at most {@link #CAP_FILL_PROBES} voxels reading the decks' density alone (no light march, no cumulus, no storm),
     * and the first voxel with deck density is shaded as any voxel (lit, hazed, banded) and finishes the remaining
     * transmittance. If none is found, one voxel at the deck's body (11 blocks above the column's base, where the
     * reference's deck always has density, or where the ray is when it is going down or level) does. Returns the remaining
     * transmittance. A partial deck can only finish its own covered share of the ray.
     */
    double capFill(double t, double dx, double dy, double dz, double tr, double[] acc, double[] hit, double[] skyHere,
                   double t1, double rayHorizontal) {
        double py = cam.y + dy * t;
        Column c = new Column();
        column(cam.x + dx * t, cam.z + dz * t, c);
        double target = Double.NaN, fillCoverage = 0;
        for (int half = 1; half >= 0; half--) {
            double base = c.v[half * 4];
            double top = c.v[half * 4 + 1];
            if (c.v[half * 4 + 3] != TYPE_DECK || !(c.edge > 0) || py < base - 40 || py > top + 12) {
                continue;
            }
            double weight = clamp01(c.v[half * 4 + 2]) * c.edge;
            if (!(weight > 0) || weight < fillCoverage) continue;
            fillCoverage = weight;
            double body = Math.min(base + 11, (base + top) / 2);
            target = dy > 1e-6 ? Math.max(py, body) : (dy < -1e-6 ? Math.min(py, Math.max(body, top - 4)) : py);
        }
        if (Double.isNaN(target)) {
            return tr;
        }
        // The walk goes on, deck density only (the main loop's voxel walk, in the camera-local frame).
        double[] anchor = anchorOf(cam.x, cam.y, cam.z);
        double ox = cam.x - anchor[0];
        double oy = cam.y - anchor[1];
        double oz = cam.z - anchor[2];
        int axis = entryAxis(t, voxelSize(t), ox, oy, oz, dx, dy, dz);
        double tt = t;
        double[] col = null;
        double tq = t;
        double[] last = new double[4];
        for (int n = 0; n < CAP_FILL_PROBES && tt < Math.min(MAX_DIST, t1); n++) {
            double v = voxelSize(tt);
            double vy = v * 0.5;
            double eps = 1e-4 * v;
            double ix = Math.floor((ox + dx * (tt + eps)) / v);
            double iy = Math.floor((oy + dy * (tt + eps)) / vy);
            double iz = Math.floor((oz + dz * (tt + eps)) / v);
            if (last[3] == v && last[0] == ix && last[1] == iy && last[2] == iz) {
                // The shader's same-voxel guard, as in the main loop.
                if (axis == 0) {
                    ix += dx > 0 ? 1 : -1;
                } else if (axis == 1) {
                    iy += dy > 0 ? 1 : -1;
                } else {
                    iz += dz > 0 ? 1 : -1;
                }
            }
            last[0] = ix;
            last[1] = iy;
            last[2] = iz;
            last[3] = v;
            double cx = anchor[0] + (ix + 0.5) * v;
            double cy = anchor[1] + (iy + 0.5) * vy;
            double cz = anchor[2] + (iz + 0.5) * v;
            double rho = deckShapeAt(cx, cy, cz, v, c);
            if (rho > 0.01) {
                fillCoverage = c.coverage;
                int faceSign = axis == 0 ? (dx > 0 ? -1 : 1) : (axis == 1 ? (dy > 0 ? -1 : 1) : (dz > 0 ? -1 : 1));
                col = shade(cx, cy, cz, v, Math.max(0.45, rho), axis, faceSign, dx, dy, dz, skyHere);
                tq = tt;
                break;
            }
            double tx = dx > 0 ? ((ix + 1) * v - ox) / dx : (dx < 0 ? (ix * v - ox) / dx : Double.POSITIVE_INFINITY);
            double ty = dy > 0 ? ((iy + 1) * vy - oy) / dy : (dy < 0 ? (iy * vy - oy) / dy : Double.POSITIVE_INFINITY);
            double tz = dz > 0 ? ((iz + 1) * v - oz) / dz : (dz < 0 ? (iz * v - oz) / dz : Double.POSITIVE_INFINITY);
            double tExit = Math.min(tx, Math.min(ty, tz));
            axis = tExit == tx ? 0 : (tExit == ty ? 1 : 2);
            tt = Math.max(tExit, tt + eps);
        }
        if (col == null) {
            tq = Math.abs(dy) > 1e-6 ? t + (target - py) / dy : t;
            double v = voxelSize(tq);
            double qx = cam.x + dx * tq;
            double qy = cam.y + dy * tq;
            double qz = cam.z + dz * tq;
            col = shade(qx, qy, qz, v, Math.max(0.45, deckOnly(qx, qy, qz, v, c)), 1, dy > 0 ? -1 : 1, dx, dy, dz,
                    skyHere);
        }
        if (col == null) {
            return tr;
        }
        // The distance fade at the fill point (the shader's cap_fill): the deck finishes the ray only as strongly as it shows.
        double f = visibleShare(tr, fillCoverage) * org.realisticworldgen.client.clouds.CloudDistanceFade.opacity(tq * rayHorizontal, fr.fadeEnd);
        if (!(f > 0)) {
            return tr;
        }
        acc[0] += tr * f * col[0];
        acc[1] += tr * f * col[1];
        acc[2] += tr * f * col[2];
        if (hit[0] == 0 && f >= 0.99) {
            hit[0] = tq;
        }
        capFilled = true;
        return tr * (1 - f);
    }

    /** The decks' optical density alone at a point, including the window fade and fractional cover. */
    double deckOnly(double x, double y, double z, double v, Column c) {
        double shape = deckShapeAt(x, y, z, v, c);
        return shape * c.coverage;
    }

    private double deckShapeAt(double x, double y, double z, double v, Column c) {
        if (y < fr.fieldYMin || y > fr.fieldYMax) {
            c.coverage = 0;
            return 0;
        }
        column(x, z, c);
        return deckShape(x, y, z, v, c) * fr.densityScale;
    }

    /** Test hook: when set, every voxel the march visits, as {centre x, y, z, width, density} (single-threaded use). */
    java.util.function.Consumer<double[]> visits;

    // ----------------------------------------------------------------------------------------- CR18 game mode ---

    /**
     * Where storms (and their rain) can have density along the ray, as three ray-distance intervals {tower start, end,
     * shaft start, end, anvil start, end}. Each is the hull over the used storms of the ray's stretch inside one part of a
     * storm: its crossing of the part's cylinder <b>and</b> of the part's height band, both widened by a voxel's footprint
     * (128) and a voxel centre's offset from the ray ({@link #STORM_ENVELOPE_MARGIN} in all).
     * <ul>
     *   <li><b>Tower</b>: the tower bubbles and the flanking line, within {@code max((3.2 towerR + 128) hs, 4.1 towerR +
     *       128)} of the centre, between the base and the drawn top ({@code topY + 128} stretched by E).</li>
     *   <li><b>Shaft</b>: the rain shaft's cylinder, between its ground and its core top (true scale).</li>
     *   <li><b>Anvil</b>: the anvil disc, between the anvil band's drawn heights.</li>
     * </ul>
     * A ray above or below a storm skips past it like any other empty band. An empty interval is {@code [+inf, -inf]}.
     */
    double[] stormEnvelope(double dx, double dy, double dz) {
        double[] env = {Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY};
        float[] s = f.storms;
        double a = dx * dx + dz * dz;
        double m = STORM_ENVELOPE_MARGIN;
        for (int slot = 0; slot < BUBBLE_SLOTS; slot++) {
            int row = slot * SoftStormPack.ROW_TEXELS * 4;
            double exag = s[row + 3];
            if (!(exag >= 1)) {
                continue;
            }
            double ox = cam.x - s[row];
            double oz = cam.z - s[row + 1];
            double baseY = s[row + 2];
            double towerR = s[row + 9];
            double hs = s[row + 10];
            double aTop = s[row + 4] - s[row + 7];
            double tower = Math.max((3.2 * towerR + 128) * hs, 4.1 * towerR + 128) + m;
            hull(env, 0, crossing(ox, oz, dx, dz, a, tower),
                    band(cam.y, dy, baseY - s[row + SoftStormPack.T_TIER * 4 + 2] - m, baseY + (s[row + 4] + 128 - baseY) * exag + m));
            int sh = row + SoftStormPack.T_SHAFT * 4;
            if (s[sh + 2] > 0) {
                hull(env, 2, crossing(cam.x - s[sh], cam.z - s[sh + 1], dx, dz, a, s[sh + 2] + 128 + m),
                        band(cam.y, dy, s[sh + 4] - m, s[sh + 5] + m));
            }
            double anvil = Math.max(s[row + 8], 4 * towerR * hs) + towerR * 1.6 * hs + 128 + m;
            hull(env, 4, crossing(ox, oz, dx, dz, a, anvil),
                    band(cam.y, dy, baseY + (s[row + 5] - 30 - baseY) * exag - m, baseY + (aTop + 128 - baseY) * exag + m));
        }
        return env;
    }

    /** Widens {@code env[at], env[at + 1]} by the intersection of two intervals (nothing when either is null or empty). */
    static void hull(double[] env, int at, double[] a, double[] b) {
        if (a == null || b == null) {
            return;
        }
        double lo = Math.max(a[0], b[0]);
        double hi = Math.min(a[1], b[1]);
        if (lo <= hi) {
            env[at] = Math.min(env[at], lo);
            env[at + 1] = Math.max(env[at + 1], hi);
        }
    }

    /** The ray's distances inside a vertical cylinder of {@code radius} around offset (ox, oz), from 0; null if none. */
    static double[] crossing(double ox, double oz, double dx, double dz, double a, double radius) {
        double cc = ox * ox + oz * oz - radius * radius;
        if (a < 1e-12) {
            return cc <= 0 ? new double[]{0, Double.POSITIVE_INFINITY} : null;
        }
        double b = ox * dx + oz * dz;
        double disc = b * b - a * cc;
        if (disc < 0) {
            return null;
        }
        double root = Math.sqrt(disc);
        double tb = (-b + root) / a;
        if (tb < 0) {
            return null;
        }
        return new double[]{Math.max(0, (-b - root) / a), tb};
    }

    /** The ray's distances between heights {@code y0} and {@code y1}, from 0; null if none. */
    static double[] band(double y, double dy, double y0, double y1) {
        if (Math.abs(dy) < 1e-9) {
            return y >= y0 && y <= y1 ? new double[]{0, Double.POSITIVE_INFINITY} : null;
        }
        double ta = (y0 - y) / dy;
        double tb = (y1 - y) / dy;
        double hi = Math.max(ta, tb);
        if (hi < 0) {
            return null;
        }
        return new double[]{Math.max(0, Math.min(ta, tb)), hi};
    }

    /**
     * CR18: how far the march may jump from {@code t} inside the storm envelope ({@link #stormGap} sphere tracing, the
     * walk's widest voxel over the jump taken into account), one block short; {@code t} itself when nothing is gained.
     */
    double stormSkip(double t, double v, double dx, double dy, double dz) {
        double px = cam.x + dx * t;
        double py = cam.y + dy * t;
        double pz = cam.z + dz * t;
        double g = stormGap(px, py, pz, v) - 1;
        double vEnd = voxelSize(t + Math.max(0, g));
        if (vEnd > v) {
            g = Math.min(g, stormGap(px, py, pz, vEnd) - 1);
        }
        return g > 0 ? t + g : t;
    }

    /**
     * How far a point may move along any line before a voxel up to {@code v} wide can find storm density (or rain, when
     * the frame draws it), over every drawn storm; {@code +inf} with none, negative when it is already close. Per part,
     * {@code W} is the widest voxel it can be sampled at ({@code v}, or the part's tier, old or new; rain is sampled at
     * the walk's voxel): the distance to the part grown by the footprint {@code W}, less {@code 0.75 W} (a sampled voxel's
     * centre lies within that of the ray).
     * Each part is bounded by a shape that holds all of its density, in drawn space:
     * <ul>
     *   <li><b>tower</b>: the bubbles grown to where the billow can still lift them above zero ({@code q > -0.336}, 1.156
     *       times their radii, horizontally times {@code hs}), inside the tower gate (from the base to the drawn
     *       {@code topY + v}, within {@code (3.2 towerR + v) hs} of the centre);</li>
     *   <li><b>anvil</b>: a box in its own (along, across) frame, {@code -1.094 back .. 1.094 front} by {@code 1.094} of
     *       its widest half width ({@code fp > -0.094}), between the drawn {@code anvilBase - 30} and {@code aTop + v};</li>
     *   <li><b>flanks</b>: each record's cylinder of {@code bound + v} from its base to the drawn {@code height + v};</li>
     *   <li><b>rain</b>: the shaft's cylinder between its ground and core top.</li>
     * </ul>
     */
    double stormGap(double px, double py, double pz, double v) {
        float[] s = f.storms;
        double best = Double.POSITIVE_INFINITY;
        for (int slot = 0; slot < BUBBLE_SLOTS; slot++) {
            int row = slot * SoftStormPack.ROW_TEXELS * 4;
            double exag = s[row + 3];
            if (!(exag >= 1)) {
                continue;
            }
            int sh = row + SoftStormPack.T_SHAFT * 4;
            if (!(1 - s[sh + 6] / 3.0 > 0)) {
                continue;
            }
            double cx = s[row];
            double cz = s[row + 1];
            double baseY = s[row + 2];
            double topY = s[row + 4];
            double anvilBase = s[row + 5];
            double aTop = topY - s[row + 7];
            double reach = s[row + 8];
            double towerR = s[row + 9];
            double hs = s[row + 10];
            int flanks = (int) s[row + 11];
            double ex = px - cx;
            double ez = pz - cz;
            double dl = Math.hypot(ex, ez);
            // CR18 fix round 1: the widest voxel each part can be sampled at (the walk's, or the part's tier, old or new).
            int tier = row + SoftStormPack.T_TIER * 4;
            double wide = Math.max(v, Math.max(StyleCTiers.newWidth(s[tier]), StyleCTiers.oldWidth(s[tier])));
            double wideA = Math.max(v, Math.max(StyleCTiers.newWidth(s[tier + 1]), StyleCTiers.oldWidth(s[tier + 1])));
            double storm = Double.POSITIVE_INFINITY;
            double drop = s[tier + 2];
            if (drop > 0) {
                double bound = Math.hypot(s[row + 14], s[row + 15]) + 1.15 * s[tier + 3];
                storm = boxDistance(dl - bound, Math.abs(py - baseY) - drop, -1);
            }
            // Tower: the gate and the bubbles.
            double gate = Math.max(Math.max(baseY - py, py - (baseY + (topY + wide - baseY) * exag)),
                    dl - (3.2 * towerR + wide) * hs);
            double bubble = Double.POSITIVE_INFINITY;
            for (int k = 0; k < BUBBLES; k++) {
                int at = (slot * BUBBLE_ROW + 1 + 2 * k) * 4;
                double r0 = f.bubbles[at + 3];
                if (!(r0 > 0)) {
                    break;
                }
                double ra = 1.156 * r0 * hs;
                double rb = 1.156 * f.bubbles[at + 4];
                double bx = px - (cx + (f.bubbles[at] - cx) * hs);
                double by = py - f.bubbles[at + 1];
                double bz = pz - (cz + (f.bubbles[at + 2] - cz) * hs);
                double hb = Math.sqrt(bx * bx + bz * bz);
                double kk = Math.sqrt(hb * hb / (ra * ra) + by * by / (rb * rb));
                // Two lower bounds on the distance to the grown ellipsoid: through its scaled sphere, and to its bounding
                // cylinder; the larger holds.
                bubble = Math.min(bubble, Math.max((kk - 1) * Math.min(ra, rb), boxDistance(hb - ra, Math.abs(by) - rb, -1)));
            }
            storm = Math.min(storm, Math.max(gate, bubble));
            // Anvil: a box in its own frame.
            double ax = s[row + 12];
            double az = s[row + 13];
            double u = ex * ax + ez * az;
            double w = -ex * az + ez * ax;
            double back = 1.6 * towerR * hs;
            double front = Math.max(reach, back);
            double hwMax = 1.5 * towerR * hs + 0.48 * front;
            double gu = Math.max(u - 1.094 * front, -1.094 * back - u);
            double gw = Math.abs(w) - 1.094 * hwMax;
            double gy = Math.max(baseY + (Math.max(baseY, anvilBase - 30) - baseY) * exag - py,
                    py - (baseY + (aTop + wideA - baseY) * exag));
            best = Math.min(best, boxDistance(gu, gw, gy) - 0.75 * wideA);
            // Flanks: each record's cylinder.
            for (int k = 0; k < Math.min(SoftStormPack.FLANKS, flanks); k++) {
                int at = row + (SoftStormPack.T_FLANK + k * REC) * 4;
                if (!(s[at + 2] > 0)) {
                    continue;
                }
                double fr2 = Math.hypot(px - (cx + s[at]), pz - (cz + s[at + 1])) - (s[at + 6] + wide);
                double fy = Math.max(baseY - py, py - (baseY + (s[at + 3] + wide) * exag));
                storm = Math.min(storm, boxDistance(fr2, fy, -1));
            }
            best = Math.min(best, storm - 0.75 * wide);
            // Rain: the shaft's cylinder, sampled at the walk's voxel.
            if (fr.rain && s[sh + 2] > 0) {
                double rr = Math.hypot(px - s[sh], pz - s[sh + 1]) - s[sh + 2];
                double ry = Math.max(s[sh + 4] - py, py - s[sh + 5]);
                best = Math.min(best, boxDistance(rr, ry, -1) - 0.75 * v);
            }
        }
        return best;
    }

    /** The distance to a box from the signed gaps along its axes (a gap of 0 or less is inside along that axis). */
    static double boxDistance(double a, double b, double c) {
        double x = Math.max(0, a);
        double y = Math.max(0, b);
        double z = Math.max(0, c);
        return Math.sqrt(x * x + y * y + z * z);
    }

    /**
     * CR18 fix round 1: the walk's voxel width inside the storms' parts. Every storm part is drawn on its own tier, at
     * least as wide as the walk's voxel there; where the ray is inside a tower's or an anvil's stretch, outside the rain
     * shafts' and outside every band where a cumulus or a deck could be found, only storms can have density, so the walk
     * steps at the narrowest storm tier ({@link #stormWalk}): each of its voxels lies inside one voxel of every storm part,
     * as the snapping wants, and the storms cost a walk voxel per own voxel instead of several. Elsewhere, the distance's
     * voxel ({@link #voxelSize}).
     */
    double walkWidth(double t, double[] env, double dy, double stormWalk) {
        double v = voxelSize(t);
        if (env == null || !(stormWalk > v)) {
            return v;
        }
        boolean part = t >= env[0] && t <= env[1] || t >= env[4] && t <= env[5];
        if (!part || t >= env[2] && t <= env[3]) {
            return v;
        }
        double y = cam.y + dy * t;
        double w = Math.max(stormWalk, tierMapWidth(fr.cumulusTierMap, v));
        double qc = w * 0.25 + 1;
        if (fr.cumulusBandLow <= fr.cumulusBandHigh && y >= fr.cumulusBandLow - qc && y <= fr.cumulusBandHigh + w + qc) {
            return v;
        }
        double qd = stormWalk * 0.25 + 1;
        if (fr.deckBandLow <= fr.deckBandHigh && y >= fr.deckBandLow - qd && y <= fr.deckBandHigh + qd) {
            return v;
        }
        return stormWalk;
    }

    /**
     * The narrowest voxel any drawn storm part is sampled at (its tier, or its previous one in a hand-over); 0 when a
     * drawn storm has no tier (then the walk never steps wider than the distance's voxel).
     */
    double stormWalk() {
        float[] s = f.storms;
        double narrowest = Double.POSITIVE_INFINITY;
        for (int slot = 0; slot < BUBBLE_SLOTS; slot++) {
            int row = slot * SoftStormPack.ROW_TEXELS * 4;
            if (!(s[row + 3] >= 1) || !(stormFade(row) > 0)) {
                continue;
            }
            int tier = row + SoftStormPack.T_TIER * 4;
            for (int k = 0; k < 2; k++) {
                double wn = StyleCTiers.newWidth(s[tier + k]);
                double wo = StyleCTiers.oldWidth(s[tier + k]);
                if (!(wn > 0) || !(wo > 0)) {
                    return 0;
                }
                narrowest = Math.min(narrowest, Math.min(wn, wo));
            }
        }
        return Double.isFinite(narrowest) ? narrowest : 0;
    }

    /** Whether ray distance {@code t} may hold storm or rain density ({@code env} null: always, the reference mode). */
    boolean inStorm(double[] env, double t) {
        if (env == null) {
            return true;
        }
        return t >= env[0] && t <= env[1] || t >= env[2] && t <= env[3] || t >= env[4] && t <= env[5];
    }

    /** A jump target from {@code t} kept short of where any part of a storm begins. */
    static double stormClamp(double[] env, double t, double target) {
        double next = target;
        for (int at = 0; at < 6; at += 2) {
            if (t < env[at]) {
                next = Math.min(next, env[at]);
            }
        }
        return next;
    }

    /**
     * Where the march may jump from {@code t} (the shader's {@code skip_to}): to the far side of the record cell holding
     * the ray if that cell is flagged {@link SoftCloudRecords#SKIP_FLAG}, or {@link SoftCloudRecords#SKIP_FLAG_NEAR} and
     * the voxel width {@code v} is at most {@link Frame#skipNearWidth}; from outside the record grid (and outside the
     * deck window) to where the ray enters the grid, or to the end. Never past {@code t1} (the caller keeps it short of
     * the storms with {@link #stormClamp}); {@code t} itself when no jump is allowed.
     */
    double skipTo(double t, double v, double dx, double dz, double t1) {
        SoftCloudRecords.Grid g = f.records;
        double gox = g.originX + fr.recordShiftX;
        double goz = g.originZ + fr.recordShiftZ;
        double px = cam.x + dx * t;
        double pz = cam.z + dz * t;
        double ix = Math.floor((px - gox) / g.cell);
        double iz = Math.floor((pz - goz) / g.cell);
        double tSkip;
        if (ix < 0 || iz < 0 || ix >= g.side || iz >= g.side) {
            if (texel(cam.originX, px, cam.blocksPerTexel) >= 0 && texel(cam.originZ, pz, cam.blocksPerTexel) >= 0) {
                return t;
            }
            double span = g.side * g.cell;
            double[] e = rayBox(cam.x, cam.z, dx, dz, gox, goz, gox + span, goz + span);
            tSkip = e != null && e[0] > t ? e[0] : (e != null && e[1] > t ? t : t1);
        } else {
            int at = ((((int) iz) * g.side + (int) ix) * REC) * 4;
            if (g.data[at + 2] > 0 || !(g.data[at + 3] >= 0.5)) {
                return t;
            }
            if (g.data[at + 3] < 0.75 && v > fr.skipNearWidth) {
                // Only the 3 by 3 neighbourhood is empty: safe for small voxels alone (SoftCloudRecords.nearSkipWidth).
                return t;
            }
            double lx = gox + ix * g.cell;
            double lz = goz + iz * g.cell;
            double tx = dx > 0 ? (lx + g.cell - cam.x) / dx : (dx < 0 ? (lx - cam.x) / dx : Double.POSITIVE_INFINITY);
            double tz = dz > 0 ? (lz + g.cell - cam.z) / dz : (dz < 0 ? (lz - cam.z) / dz : Double.POSITIVE_INFINITY);
            tSkip = Math.min(tx, tz);
        }
        return Math.min(tSkip, t1);
    }

    /**
     * Where the march may jump from {@code t} by height (the shader's {@code band_skip}), at voxel width {@code v}: when
     * the ray is outside both bands, to where it next enters one, or to the end if it never does; never past the end of
     * this voxel tier or {@code t1} (the caller keeps it short of the storms); {@code t} itself inside a band. The bands
     * are widened for this tier: a voxel centre lies within a quarter of the width (half the voxel's height) of the ray,
     * and a cumulus reaches one footprint {@code v} above its top.
     */
    double bandSkip(double t, double v, double dy, double t1) {
        double y = cam.y + dy * t;
        double next = t1;
        double q = v * 0.25 + 1;
        // A record is sampled on its own tier: up to a quarter of that width below or above the walk's voxel, with that
        // footprint above its top (CR18 fix round 1). From where a record wider than the walk's voxel can be met, the
        // widest tier a voxel of this walk width can meet widens the band.
        double wide = tierMapWidth(fr.cumulusTierMap, v);
        double from = tierFrom(fr, v);
        double w = t >= from ? wide : v;
        double[] land = bandLanding(t, y, dy, w, q, next);
        if (land[0] < 0) {
            return t;
        }
        next = land[0];
        if (w < wide && next > from) {
            land = bandLanding(t, y, dy, wide, q, next);
            next = land[0] < 0 ? Math.max(t, from) : land[0];
        }
        if (v < 128) {
            next = Math.min(next, 150 * v);
        }
        return Math.max(t, Math.min(next, t1));
    }

    /**
     * Where the ray at {@code t} (height {@code y}) next enters the cumulus band widened for record voxels {@code w} or the
     * deck band widened by {@code q}, at most {@code next}; {-1} when it is inside one.
     */
    private double[] bandLanding(double t, double y, double dy, double w, double q, double next) {
        double qc = w * 0.25 + 1;
        double[][] bands = {{fr.cumulusBandLow - qc, fr.cumulusBandHigh + w + qc}, {fr.deckBandLow - q, fr.deckBandHigh + q}};
        for (double[] b : bands) {
            if (!(b[0] <= b[1])) {
                continue;
            }
            if (y >= b[0] && y <= b[1]) {
                return new double[]{-1};
            }
            if (dy > 0 && y < b[0]) {
                next = Math.min(next, (b[0] - cam.y) / dy);
            } else if (dy < 0 && y > b[1]) {
                next = Math.min(next, (b[1] - cam.y) / dy);
            }
        }
        return new double[]{next};
    }

    /** The ray distance from which a record wider than walk voxels {@code v} can be met (the frame's tier map). */
    static double tierFrom(Frame fr, double v) {
        int n = walkTier(v);
        int packed = n < 3 ? fr.cumulusTierFromLow : fr.cumulusTierFromHigh;
        int units = (packed >> (8 * (n % 3))) & 0xFF;
        return units >= 255 ? Double.POSITIVE_INFINITY : units * v;
    }

    /** The walk tier index of a voxel width (4 is 0, 128 is 5). */
    static int walkTier(double v) {
        int n = 0;
        for (double w = 4; w < v && n < 5; w *= 2) {
            n++;
        }
        return n;
    }

    /** The widest record tier a walk voxel of width {@code v} can meet under a tier map: at least {@code v}. */
    static double tierMapWidth(int map, double v) {
        int idx = (map >> (3 * walkTier(v))) & 7;
        return Math.max(v, 4 * (double) (1 << Math.min(5, idx)));
    }

    /** The ray's entry and exit of an XZ box, or null when it misses it (the slab method). */
    static double[] rayBox(double ox, double oz, double dx, double dz, double x0, double z0, double x1, double z1) {
        double lo = Double.NEGATIVE_INFINITY;
        double hi = Double.POSITIVE_INFINITY;
        if (dx != 0) {
            double a = (x0 - ox) / dx;
            double b = (x1 - ox) / dx;
            lo = Math.max(lo, Math.min(a, b));
            hi = Math.min(hi, Math.max(a, b));
        } else if (ox < x0 || ox > x1) {
            return null;
        }
        if (dz != 0) {
            double a = (z0 - oz) / dz;
            double b = (z1 - oz) / dz;
            lo = Math.max(lo, Math.min(a, b));
            hi = Math.min(hi, Math.max(a, b));
        } else if (oz < z0 || oz > z1) {
            return null;
        }
        return hi >= lo ? new double[]{lo, hi} : null;
    }

    /** The axis of the face through which the ray entered the voxel that holds ray distance {@code t} (local frame). */
    static int entryAxis(double t, double v, double ox, double oy, double oz, double dx, double dy, double dz) {
        double vy = v * 0.5;
        double eps = 1e-4 * v;
        double ix = Math.floor((ox + dx * (t + eps)) / v);
        double iy = Math.floor((oy + dy * (t + eps)) / vy);
        double iz = Math.floor((oz + dz * (t + eps)) / v);
        double ex = dx > 0 ? (ix * v - ox) / dx : (dx < 0 ? ((ix + 1) * v - ox) / dx : Double.NEGATIVE_INFINITY);
        double ey = dy > 0 ? (iy * vy - oy) / dy : (dy < 0 ? ((iy + 1) * vy - oy) / dy : Double.NEGATIVE_INFINITY);
        double ez = dz > 0 ? (iz * v - oz) / dz : (dz < 0 ? ((iz + 1) * v - oz) / dz : Double.NEGATIVE_INFINITY);
        return ex >= ey && ex >= ez ? 0 : (ey >= ez ? 1 : 2);
    }

    /**
     * The reference's {@code rain}, on the shared {@code RainShaft} envelope: inside a storm's shaft cylinder (radius
     * already widened by {@code sqrt E}) between the ground and the core top, a soft-walled column times the shaft's
     * intensity, its stepped fade, a fall-off toward the ground and vertical streaks (noise stretched 600 to 70, sampled
     * relative to the shaft and seeded by the storm). 0 outside every shaft.
     */
    double rainDensity(double x, double y, double z, double v) {
        double d = 0;
        float[] s = f.storms;
        for (int slot = 0; slot < BUBBLE_SLOTS; slot++) {
            int row = slot * SoftStormPack.ROW_TEXELS * 4;
            if (!(s[row + 3] >= 1)) {
                continue;
            }
            int a = row + SoftStormPack.T_SHAFT * 4;
            double radius = s[a + 2];
            if (!(radius > 0)) {
                continue;
            }
            double g0 = s[a + 4];
            double g1 = s[a + 5];
            if (y < g0 || y > g1) {
                continue;
            }
            double ex = x - s[a];
            double ez = z - s[a + 1];
            double r = Math.sqrt(ex * ex + ez * ez);
            if (r >= radius) {
                continue;
            }
            double wall = 1 - smoothstep(0.55 * radius, radius, r);
            double streak = noise(((long) s[a + 7]) ^ 0x5A1L, ex / 70, y / 600, ez / 70);
            double amp = Math.min(1, 70 / (1.5 * v));
            double fall = 0.55 + 0.45 * smoothstep(g0, g1, y);
            double fade = 1 - s[a + 6] / 3.0;
            d = Math.max(d, s[a + 3] * fade * wall * fall * (0.75 + 0.5 * amp * (streak - 0.5)));
        }
        return d;
    }

    /** The reference's rain voxel: stepped see-through levels, lit by the diffuse light under the cloud, hazed, banded. */
    double[] shadeRain(double cx, double cy, double cz, double v, double rho, double[] skyHere) {
        double alpha = quantRain(1 - Math.exp(-RAIN_SIGMA * rho * v));
        if (alpha <= 0) {
            return null;
        }
        double tauU = tauAlong(cx, cy, cz, 0, 1, 0, Math.max(v * 0.5, 8), LIGHT_STEPS_UP);
        double tdiff = 1 / (1 + 0.18 * tauU);
        double[] col = new double[3];
        for (int i = 0; i < 3; i++) {
            col[i] = RAIN_COLOUR[i] * (skyAmbient[i] + fr.lightColour[i] * Math.max(0, fr.lightY) * 0.35)
                    * (0.25 + 0.75 * tdiff);
        }
        double ox = cx - cam.x;
        double oy = cy - cam.y;
        double oz = cz - cam.z;
        double haze = cloudHaze(oy, Math.sqrt(ox * ox + oy * oy + oz * oz));
        for (int i = 0; i < 3; i++) {
            col[i] = col[i] * (1 - haze) + skyHere[i] * haze;
        }
        band(col, fr.bands);
        return new double[]{col[0], col[1], col[2], alpha};
    }

    /** The reference's rain levels: 0, 0.05, 0.10, 0.20, 0.35. */
    static double quantRain(double a) {
        if (a < 0.025) {
            return 0;
        }
        if (a < 0.075) {
            return 0.05;
        }
        if (a < 0.15) {
            return 0.10;
        }
        if (a < 0.28) {
            return 0.20;
        }
        return 0.35;
    }

    /**
     * The reference's crepuscular air light, with {@link #AIR_SAMPLES} samples to {@code min(tEnd, 14 km)}: in-scattered
     * sunlight along the ray, each sample's sunlight shadowed by the cloud field (a short light march), the haze density
     * of the shared model, and the lit share of the path quantised to quarters, so shafts and shadow lanes have hard
     * edges. Sun only; 0 outside the forward-scattering cone. Returns the gain on the key-light colour.
     */
    double airLight(double dx, double dy, double dz, double tEnd) {
        if (!fr.lightIsSun || fr.lightY < 0) {
            return 0;
        }
        double phase = hgNorm(dx * fr.lightX + dy * fr.lightY + dz * fr.lightZ, 0.76);
        if (phase < 0.6) {
            return 0;
        }
        double end = Math.min(tEnd, AIR_RANGE);
        if (dy < 0) {
            // Only above the ground reference: the reference stopped at the terrain, which the march does not know.
            end = Math.min(end, Math.max(0, (fr.hazeGroundY - cam.y) / dy));
        }
        double h = Math.max(fr.hazeHeight, 1.0);
        double sum = 0;
        double total = 0;
        double prev = 0;
        for (int i = 0; i < AIR_SAMPLES; i++) {
            double t = end * Math.pow((i + 0.5) / AIR_SAMPLES, 1.7);
            double t2 = end * Math.pow((i + 1.0) / AIR_SAMPLES, 1.7);
            double ds = t2 - prev;
            prev = t2;
            double py = cam.y + dy * t;
            double beta = fr.hazeInvLength * Math.exp(-Math.max(0, py - fr.hazeGroundY) / h);
            double trans = Math.exp(-hazeTau(dy * t, t));
            double vis = Math.exp(-tauAlong(cam.x + dx * t, py, cam.z + dz * t, fr.lightX, fr.lightY, fr.lightZ,
                    AIR_FOOTPRINT, AIR_LIGHT_STEPS));
            sum += beta * trans * vis * ds;
            total += beta * trans * ds;
        }
        if (!(total > 0)) {
            return 0;
        }
        double lit = Math.floor(sum / total * 4 + 0.5) / 4;
        return 0.24 * phase * total * lit;
    }

    /** The haze's optical depth along a sight line (the shared {@code cloud_haze} before its exponent and steps). */
    double hazeTau(double offsetY, double distance) {
        double hHeight = Math.max(fr.hazeHeight, 1.0);
        double y0 = fr.hazeCameraY - fr.hazeGroundY;
        double y1 = y0 + offsetY;
        double dy = y1 - y0;
        double rho0 = Math.exp(-Math.max(y0, 0) / hHeight);
        double meanRho = Math.abs(dy) < 1.0 ? rho0
                : hHeight * (Math.exp(-Math.max(y0, 0) / hHeight) - Math.exp(-Math.max(y1, 0) / hHeight)) / dy;
        return distance * meanRho * fr.hazeInvLength;
    }

    static double smoothstep(double e0, double e1, double x) {
        double t = clamp01((x - e0) / (e1 - e0));
        return t * t * (3 - 2 * t);
    }

    static double srgbToLinear(double c) {
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    // --------------------------------------------------------------------------------------------- encode ---

    /** The reference's {@code pack}: hue-preserving shoulder above 0.8, then linear to sRGB, quantised to 8 bits. */
    static double[] encode(double r, double g, double b) {
        double m = Math.max(r, Math.max(g, b));
        if (m > 0.8) {
            double mm = 0.8 + (m - 0.8) / (1 + (m - 0.8) * 1.5);
            double k = mm / m;
            r *= k;
            g *= k;
            b *= k;
        }
        return new double[]{encodeChannel(r), encodeChannel(g), encodeChannel(b)};
    }

    static double encodeChannel(double x) {
        double c = clamp01(x);
        double s = c <= 0.0031308 ? c * 12.92 : 1.055 * Math.pow(c, 1 / 2.4) - 0.055;
        return Math.round(clamp01(s) * 255) / 255.0;
    }

    static double clamp01(double x) {
        return x < 0 ? 0 : (x > 1 ? 1 : x);
    }

    static double sq(double x) {
        return x * x;
    }
}
