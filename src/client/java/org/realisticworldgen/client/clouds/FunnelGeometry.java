package org.realisticworldgen.client.clouds;

import org.realisticworldgen.planet.atmosphere.FunnelLaw;

import java.util.Arrays;

/**
 * The tornado funnel as textured quads (SEVERE-VORTICES-V2 6.1 and 6.5, task SV-8a). Pure geometry, no Minecraft types, tested
 * and previewed like {@code WispStrip}: {@link #build} turns one tornado's {@link Params} into quads of six layers (the
 * funnel body, the rope, the wall cloud, the debris base, the dust skirt and the rain wrap) in a {@link Scene}; the renderer
 * only uploads them.
 *
 * <p><b>Mapping, square texels.</b> The funnel texture (32 x 64 texels) is one tile per {@value #BAND_TILE} blocks around and
 * one tile per {@value #TILE_UP} blocks up, so a texel is 1.5 x 1.5 blocks. The cone is 3.6 times wider at the top than at the
 * foot, so each ring carries a power-of-two number of tiles {@link #repeats} (a tile spans 34 to 68 blocks around) and a
 * segment whose two rings differ is drawn twice, once with each tiling, with complementary alpha across the segment (the
 * cross-fade band). The texture must be sampled with a REPEAT sampler: the bands turn (U scrolls with the integrated spin
 * {@code omega_vis = 0.25 v / rc}) and rise (V scrolls 0.5 tiles per second).
 *
 * <p>Vertices beyond {@code 0.75 F} go through {@link FarPlane#compressView} (direction exact, so the angular size is kept),
 * the width is multiplied by {@link FarStormScale#horizontalFactor} and a funnel is never thinner than
 * {@value #MIN_DEGREES} degrees on screen. Output is camera-relative floats; the pose is the identity.
 */
public final class FunnelGeometry {
    /** Layers, one render type each. */
    public static final int BAND = 0, ROPE = 1, WALL = 2, DEBRIS = 3, SKIRT = 4, RAIN = 5, LAYERS = 10;
    /** Quads for the whole frame; more tornadoes are demoted a tier, nearest first ({@link #assignTiers}). */
    public static final int MAX_QUADS = 2_500;
    /** {@code VortexRec} kinds (3 is the band tornado; 4 is SV-18's landspout, which has the rope look). */
    public static final int KIND_TORNADO = 1, KIND_WATERSPOUT = 2, KIND_BAND = 3, KIND_LANDSPOUT = 4;
    public static final int FORMING = FunnelLaw.FORMING, MATURE = FunnelLaw.MATURE, ROPE_STAGE = FunnelLaw.ROPE;

    /** Alphas of 6.1: funnel, rope, wall, debris base, skirt, rain wrap. */
    public static final double A_FUNNEL = 0.85, A_ROPE = 0.75, A_WALL = 0.9, A_DEBRIS = 0.7, A_SKIRT = 0.5, A_RAIN = 0.35;
    /** Blocks per tile around for the band and rope textures, and up for both. */
    public static final double BAND_TILE = 48, ROPE_TILE = 24, TILE_UP = 96;
    /** Least apparent width of a funnel, degrees (44 blocks at 10 km). */
    public static final double MIN_DEGREES = 0.25;
    /** Visible to 15 km by day; the last 3 km fade out. */
    public static final double VISIBLE = 15_000, FADE = 3_000;
    /** The rain rate (mm per tick) at which the rain wrap is fully opaque and the occlusion law is normalised. */
    public static final double RAIN_REF = 0.05;
    /** Funnel rise, tiles per second, and the cap of the visual spin, rad/s. */
    public static final double RISE = 0.5, OMEGA_CAP = 2.5;
    /** Dust and rain layers are clear within this many blocks of the camera and full from {@code NEAR_CLEAR + NEAR_SPAN}. */
    public static final double NEAR_CLEAR = 12, NEAR_SPAN = 36;

    private static final double MIN_RAD = Math.toRadians(MIN_DEGREES);
    private static final int[] FACETS = {16, 12, 8, 6}, SEGMENTS = {20, 12, 6, 4};

    private FunnelGeometry() {}

    /** Everything one tornado needs; fill, call {@link #build}, reuse. */
    public static final class Params {
        /** Axis (the funnel's centre at the ground), ground height there, cloud base (absolute). */
        public double cx, cz, groundY = 64, baseY = 190;
        /** Look E only, horizontal offset to the forming wall inside its parent. */
        public double rootX, rootZ;
        /** The un-projected ground estimate the funnel's SHAPE is measured from (NaN: groundY); a far foot projected below it only extends the lowest section. */
        public double shapeGroundY = Double.NaN;
        /** Core radius, wind factor of the stage (0 to 1), funnel reach (0 to 1), stage ordinal, kind. */
        public double rc = 30, windFactor = 1, reach = 1;
        public int stage = MATURE, kind = KIND_TORNADO;
        /** Motion, m/s, and the current wind, m/s. */
        public double vx, vz, vmax = 60;
        /** +1 counter-clockwise on the map, -1 clockwise. */
        public int sense = 1;
        /** The integrated visual spin (radians) and the clock for the rise and the rope snake (seconds). */
        public double spin, time;
        /** Detail tier 0 to 3 ({@link #tierOf}). */
        public int tier;
        /** Camera, and the far plane in blocks. */
        public double camX, camY, camZ, depthFar = 2_048;
        /** Opacity factor: presence times funnel alpha times the health fade (0 to 1). */
        public double alpha = 1;
        /** Rain at the tornado, mm per tick (the rain wrap and the occlusion law), and the camera's sky darkness (0 to 1). */
        public double rain, darkness;
        /** Night 0 (day) to 1 and the lightning flash lift 0 to 1 (the funnel is lit by flashes). */
        public double night, flash;
        /** Map colour (RGB) of the block under the axis, and the ground height at 8 points round the axis, east first, clockwise on the map. */
        public int groundRgb = 0x976D4D;
        public final double[] ground8 = new double[8];
        /** Look E (TL-e): the vortex id (the seed of every hash), the palette light {@code key rgb, ambient rgb, bounce rgb, rim, key direction xyz}. */
        public long id;
        public final double[] lt = {1.0, 0.98, 0.95, 0.92, 0.95, 1.0, 0.06, 0.07, 0.05, 1.0, 0.2, 0.95, 0.2};
        /** Haze weight toward the fog colour (the clouds' law), that colour, the luma of the sky behind the funnel and the least gap to it. */
        public double hazeW;
        public int hazeRgb = 0xB8C8E0;
        /** Vanilla's cloud colour (RGB, rain and thunder darkened): the storm deck's own tint, which the wall-cloud mound hangs from. */
        public int cloudRgb = 0x808890;
        public double backdrop = 0.7, guardDelta = 0.20;
        /** Tallest canopy round the axis above the ground, blocks, and the angle (radians) of 4 pixels on this screen. */
        public double canopy, pxRad = 0.0045;

        public Params() {Arrays.fill(ground8, Double.NaN);}
    }

    /** One layer's vertices: four per quad, camera-relative, with the texture coordinates and an ARGB colour. */
    public static final class Mesh {
        public float[] x = new float[256], y = new float[256], z = new float[256], u = new float[256], v = new float[256];
        public int[] argb = new int[256];
        /** Quads held (vertices {@code 4 n}). */
        public int quads;

        void put(float px, float py, float pz, float pu, float pv, int c) {
            int i = quads * 4 + (pending++);
            if (i >= x.length) {
                int n = x.length * 2;
                x = Arrays.copyOf(x, n); y = Arrays.copyOf(y, n); z = Arrays.copyOf(z, n);
                u = Arrays.copyOf(u, n); v = Arrays.copyOf(v, n); argb = Arrays.copyOf(argb, n);
            }
            x[i] = px; y[i] = py; z[i] = pz; u[i] = pu; v[i] = pv; argb[i] = c;
        }

        private int pending;
    }

    /** The quads of a frame. */
    public static final class Scene {
        public final Mesh[] layers = new Mesh[LAYERS];
        /** All quads of all layers. */
        public int total;
        private double camX, camY, camZ, depthFar = 2_048, farStart = 0.75 * 2_048;
        private final double[] tmp = new double[3];
        /** Segments drawn twice for a cross-fade (counted per call of {@link #build}, summed). */
        public int crossFaded;
        /** Look E: dust and rain are not faded near the eye (the geometry drops what is too close). */
        public boolean lookE;

        public Scene() {for (int i = 0; i < LAYERS; i++) layers[i] = new Mesh();}

        public void clear() {
            for (Mesh m : layers) {m.quads = 0; m.pending = 0;}
            total = 0;
            crossFaded = 0;
            lookE = false;
        }

        void camera(double x, double y, double z, double far) {
            camX = x; camY = y; camZ = z; depthFar = far; farStart = FarPlane.start(far);
        }

        /** Reserves one quad of {@code layer}; false when the frame's budget is spent. */
        boolean open(int layer) {
            if (total >= MAX_QUADS) return false;
            total++;
            layers[layer].pending = 0;
            return true;
        }

        void put(int layer, double x, double y, double z, double u, double v, int argb) {
            double dx = x - camX, dy = y - camY, dz = z - camZ;
            double d2 = dx * dx + dy * dy + dz * dz;
            if (!lookE && layer >= DEBRIS && layer != WALL) {
                // dust and rain thin out round the eye: standing in the skirt must not hide the funnel
                double f = Math.max(0, Math.min(1, (Math.sqrt(d2) - NEAR_CLEAR) / NEAR_SPAN));
                argb = ((int) Math.round((argb >>> 24) * f) << 24) | (argb & 0xFFFFFF);
            }
            if (d2 > farStart * farStart) {
                FarPlane.compressView(dx, dy, dz, depthFar, tmp);
                dx = tmp[0]; dy = tmp[1]; dz = tmp[2];
            }
            layers[layer].put((float) dx, (float) dy, (float) dz, (float) u, (float) v, argb);
        }

        void close(int layer) {
            Mesh m = layers[layer];
            m.quads++;
            m.pending = 0;
        }
    }

    // ---------------------------------------------------------------------------------------------------- the laws

    /** The detail tier of a tornado at horizontal distance {@code d} with core radius {@code rc} (6.5), 4 beyond 15 km. */
    public static int tierOf(double d, double rc) {
        if (d < 3 * rc + 64) return 0;
        if (d < 600) return 1;
        if (d < 2_500) return 2;
        return d < VISIBLE ? 3 : 4;
    }

    /**
     * Tiers for tornadoes sorted nearest first: by distance, then at most four tornadoes keep tier 0 or 1 and every
     * further one is demoted one tier (6.5). {@code tier[i] == 4} means not drawn.
     */
    public static void assignTiers(double[] dist, double[] rc, int n, int[] tier) {
        int near = 0;
        for (int i = 0; i < n; i++) {
            int t = tierOf(dist[i], rc[i]);
            if (t <= 1 && ++near > 4) t++;
            tier[i] = t;
        }
    }

    /** {@code 0.25 v / rc}, rad/s, capped; the declared slow-down of the true angular speed. */
    public static double omegaVis(double v, double rc) {
        return Math.min(OMEGA_CAP, 0.25 * Math.max(0, v) / Math.max(1, rc));
    }

    /** Tiles around one ring of radius {@code r}: a power of two, at least 1 (very thin ropes floor at one tile). */
    public static int repeats(double r, double tileAround) {
        double n = 2 * Math.PI * r / tileAround;
        if (!(n > 1)) return 1;
        int e = (int) Math.round(Math.log(n) / Math.log(2));
        return 1 << Math.max(0, Math.min(8, e));
    }

    /** Texel width over texel height for a ring of radius {@code r}: 1 is square; the tiling keeps it within 0.7 and 1.42. */
    public static double texelAspect(double r, double tileAround, double texelsAround) {
        return (2 * Math.PI * r / repeats(r, tileAround) / texelsAround) / (TILE_UP / 64.0);
    }

    /** Opacity of the funnel through the rain shaft (V1 3.3): {@code exp(-3 S rate / 0.05)}, {@code S} 0 to 1 the share of the path in rain. */
    public static double rainOcclusion(double rate, double s) {
        if (!(rate > 0) || !(s > 0)) return 1;
        return Math.exp(-3.0 * Math.min(1, s) * rate / RAIN_REF);
    }

    /** Alpha of the rain wrap: 0 in dry air, {@value #A_RAIN} from 0.05 mm per tick. */
    public static double rainWrapAlpha(double rate) {
        return A_RAIN * Math.max(0, Math.min(1, rate / RAIN_REF));
    }

    /** Fade to 0 between 12 and 15 km. */
    public static double distanceFade(double d) {
        return Math.max(0, Math.min(1, (VISIBLE - d) / FADE));
    }

    /** How much of its daylight colour a funnel loses at full night: 45%, so a pale funnel still shows against a dark sky (TL-core: 88% made it black on black). */
    public static final double NIGHT_DIM = 0.45;
    /** Rain never hides more than 40% of a funnel: the shaft is drawn separately and a funnel must stay readable at 1 km (TL-core). */
    public static final double OCCLUSION_FLOOR = 0.6;

    /** Daylight factor of a funnel colour: 1 by day, {@code 1 - NIGHT_DIM} at night, lifted by a lightning flash. */
    public static double light(double night, double flash) {
        return Math.min(1, 1 - NIGHT_DIM * Math.max(0, Math.min(1, night)) + Math.max(0, flash));
    }

    /**
     * Funnel and wall tint: {@code mix(#E8ECF0, #98A0A8, darkness)}, dimmed at night, lifted by a flash (6.1). The dark end was
     * #4A5058, the same value as an overcast sky: the funnel vanished (TL-core).
     */
    public static int tint(double darkness, double night, double flash) {
        double k = Math.max(0, Math.min(1, darkness));
        double light = light(night, flash);
        int r = (int) Math.round((0xE8 + (0x98 - 0xE8) * k) * light);
        int g = (int) Math.round((0xEC + (0xA0 - 0xEC) * k) * light);
        int b = (int) Math.round((0xF0 + (0xA8 - 0xF0) * k) * light);
        return (r << 16) | (g << 8) | b;
    }

    /** The dust colour every ground tint is pulled halfway toward: soil, so grass and sand do not turn the cloud into a hedge. */
    public static final int DUST = 0xB09A7C;

    /**
     * Debris and skirt tint: the ground map colour times 0.8 (6.1), pulled halfway toward {@link #DUST} (a grass-green skirt
     * reads as a hedge: the picture decided, and the tornado scours grass to dirt under it anyway) and lifted toward white
     * by 50% so the earth-toned texture stays readable.
     */
    public static int groundTint(int rgb, double night, double flash) {
        double light = light(night, flash);
        int out = 0;
        for (int s = 16; s >= 0; s -= 8) {
            double c = ((rgb >> s & 255) * 0.5 + (DUST >> s & 255) * 0.5) * 0.8;
            c = (c + (255 - c) * 0.5) * light;
            out |= Math.max(0, Math.min(255, (int) Math.round(c))) << s;
        }
        return out;
    }

    private static int argb(double alpha, int rgb) {
        int a = (int) Math.round(255 * Math.max(0, Math.min(1, alpha)));
        return a << 24 | (rgb & 0xFFFFFF);
    }

    /** The drawn half-width of the funnel at height fraction {@code h01} (the law, times the waterspout and far factors, before the angular floor). */
    public static double radiusAt(Params p, double h01) {
        double dist = Math.hypot(p.cx - p.camX, p.cz - p.camZ);
        double hf = FarStormScale.horizontalFactor(FarStormScale.factor(dist));
        return FunnelLaw.radius(h01, p.rc, p.reach, p.windFactor, lawStage(p)) * widthScale(p) * hf;
    }

    private static int lawStage(Params p) {
        return p.kind == KIND_LANDSPOUT ? ROPE_STAGE : p.stage;
    }

    private static boolean rope(Params p) {
        return p.kind == KIND_LANDSPOUT || p.stage == ROPE_STAGE;
    }

    private static double widthScale(Params p) {
        return p.kind == KIND_WATERSPOUT ? 0.6 : 1.0;
    }

    private static double frac(double v) {
        return v - Math.floor(v);
    }

    // ---------------------------------------------------------------------------------------------------- the build

    /**
     * Appends one tornado's quads to {@code s} (call {@link Scene#clear} once a frame). A tornado beyond 15 km, fully
     * transparent or at tier 4 adds nothing.
     */
    public static void build(Params p, Scene s) {
        if (p.tier > 3 || !(p.alpha > 0)) return;
        double dist = Math.hypot(p.cx - p.camX, p.cz - p.camZ);
        double fade = distanceFade(dist) * p.alpha;
        if (!(fade > 0.004)) return;
        s.camera(p.camX, p.camY, p.camZ, p.depthFar);
        double h = Math.max(20, p.baseY - p.groundY);
        double occl = Math.max(OCCLUSION_FLOOR, rainOcclusion(p.rain, Math.min(1, dist / 2_000.0)));
        int tint = tint(p.darkness, p.night, p.flash);
        int tier = Math.max(0, p.tier);
        funnel(p, s, h, fade * occl, tint, tier);
        wall(p, s, h, fade * occl, tint, tier);
        if (p.kind != KIND_WATERSPOUT && tier <= 1) {
            int ground = groundTint(p.groundRgb, p.night, p.flash);
            debris(p, s, h, fade * occl, ground, tier);
            skirt(p, s, fade * occl, ground, tier);
        }
        if (tier == 0) rain(p, s, h, fade, tint);
    }

    private static void funnel(Params p, Scene s, double h, double fade, int tint, int tier) {
        double reach = Math.max(0, Math.min(1, p.reach));
        if (reach < 0.02) return;
        boolean rope = rope(p);
        int n = FACETS[tier], seg = SEGMENTS[tier];
        int layer = rope ? ROPE : BAND;
        double tile = rope ? ROPE_TILE : BAND_TILE;
        double alphaBase = (rope ? A_ROPE : A_FUNNEL) * fade;
        double b0 = 1 - reach;
        double sp = Math.hypot(p.vx, p.vz);
        double ux = sp > 1e-6 ? p.vx / sp : 1, uz = sp > 1e-6 ? p.vz / sp : 0;
        double lean = 0.25 * h * Math.min(2, sp / 15.0);
        double rise = frac(RISE * p.time);
        double[] px = new double[seg + 1], pz = new double[seg + 1], py = new double[seg + 1], pr = new double[seg + 1];
        int[] rep = new int[seg + 1];
        for (int k = 0; k <= seg; k++) {
            double h01 = b0 + (1 - b0) * k / seg;
            double r = radiusAt(p, h01);
            if (reach < 0.999 && k < 3) r *= 0.4 + 0.6 * (k / 3.0) * (k / 3.0) * (3 - 2 * (k / 3.0));
            double off = lean * h01;
            double cxk = p.cx + ux * off, czk = p.cz + uz * off;
            if (rope) {
                double snake = ropeBend(h, h01, p.time);
                cxk += -uz * snake;
                czk += ux * snake;
            }
            double yk = p.groundY + h01 * h;
            double dk = Math.sqrt((cxk - p.camX) * (cxk - p.camX) + (yk - p.camY) * (yk - p.camY) + (czk - p.camZ) * (czk - p.camZ));
            // the floor is for the silhouette: a polygon of n facets is as narrow as cos(pi/n) of its circle seen across two corners
            r = Math.max(r, dk * MIN_RAD / 2 / Math.cos(Math.PI / n));
            px[k] = cxk; pz[k] = czk; py[k] = yk; pr[k] = r;
            rep[k] = repeats(r, tile);
        }
        double[] cos = new double[n + 1], sin = new double[n + 1];
        for (int j = 0; j <= n; j++) {
            double a = 2 * Math.PI * (j % n) / n;
            cos[j] = Math.cos(a); sin[j] = Math.sin(a);
        }
        for (int k = 0; k < seg; k++) {
            if (rep[k] == rep[k + 1]) {
                if (!segment(p, s, layer, n, k, rep[k], 1, 1, px, py, pz, pr, cos, sin, rise, alphaBase, tint)) return;
            } else {
                s.crossFaded++;
                if (!segment(p, s, layer, n, k, rep[k], 1, 0, px, py, pz, pr, cos, sin, rise, alphaBase, tint)) return;
                if (!segment(p, s, layer, n, k, rep[k + 1], 0, 1, px, py, pz, pr, cos, sin, rise, alphaBase, tint)) return;
            }
        }
    }

    /** One ring-to-ring band of {@code n} facets with one tiling and the alpha weights at its two rings. */
    private static boolean segment(Params p, Scene s, int layer, int n, int k, int tiles, double w0, double w1,
                                   double[] px, double[] py, double[] pz, double[] pr, double[] cos, double[] sin,
                                   double rise, double alphaBase, int tint) {
        double uOff = frac(p.sense * p.spin / (2 * Math.PI) * tiles);
        double v0 = -(py[k] - p.groundY) / TILE_UP + rise, v1 = -(py[k + 1] - p.groundY) / TILE_UP + rise;
        int c0 = argb(alphaBase * w0, tint), c1 = argb(alphaBase * w1, tint);
        for (int j = 0; j < n; j++) {
            if (!s.open(layer)) return false;
            double u0 = (double) j * tiles / n + uOff, u1 = (double) (j + 1) * tiles / n + uOff;
            s.put(layer, px[k] + pr[k] * cos[j], py[k], pz[k] + pr[k] * sin[j], u0, v0, c0);
            s.put(layer, px[k] + pr[k] * cos[j + 1], py[k], pz[k] + pr[k] * sin[j + 1], u1, v0, c0);
            s.put(layer, px[k + 1] + pr[k + 1] * cos[j + 1], py[k + 1], pz[k + 1] + pr[k + 1] * sin[j + 1], u1, v1, c1);
            s.put(layer, px[k + 1] + pr[k + 1] * cos[j], py[k + 1], pz[k + 1] + pr[k + 1] * sin[j], u0, v1, c1);
            s.close(layer);
        }
        return true;
    }

    /** Wall collar radius: {@code clamp(3.4 rc, 70, 280)} blocks (was {@code clamp(6 rc, 150, 600)}: a lid four to eight times wider than the funnel). */
    public static double wallRadius(double rc) {
        return Math.max(70, Math.min(280, 3.4 * rc));
    }

    // The rope can wander beneath the cloud. Ease the bend out where the wall meets the neck.
    private static double ropeBend(double h, double v, double time) {
        return 0.3 * h * v * Math.min(1, 3 * (1 - v)) * Math.sin(4 * Math.PI * v + 0.9 * time);
    }

    private static final int[] WALL_N = {28, 20, 14, 8};
    private static final double[] WIDTH = {1, 0.78, 0.46, 0};
    private static final double[] DEPTH = {0, 0.10, 0.41, 0.88};
    private static final double[] OPACITY = {0.12, 0.70, 0.92, 0.86};
    private static final double[] FOLD = {0.21, 0.15, 0.09, 0.05};

    /** The rim overlaps the local deck. The dark, torn underside follows the leaning neck down into the funnel. */
    private static void wall(Params p, Scene s, double h, double fade, int tint, int tier) {
        if (!(p.reach >= 0.02)) return;
        int n = WALL_N[tier];
        double hf = FarStormScale.horizontalFactor(FarStormScale.factor(Math.hypot(p.cx - p.camX, p.cz - p.camZ)));
        double outer = wallRadius(p.rc) * hf;
        double drop = Math.min(h * p.reach, FunnelGeometryE.moundDrop(p, Math.max(20, p.baseY - FunnelGeometryE.shapeGround(p))));
        double speed = Math.hypot(p.vx, p.vz);
        double ux = speed > 1e-6 ? p.vx / speed : 1, uz = speed > 1e-6 ? p.vz / speed : 0;
        double lean = 0.25 * h * Math.min(2, speed / 15.0);
        double rot = FunnelDeck.rotation(p);
        long seed = FunnelGeometryE.mix(p.id * 0x9E3779B97F4A7C15L + 12345);
        double throat = Math.min(outer * 0.32, 0.56 * radiusAt(p, 1 - drop / h));
        int tiles = Math.max(3, (int) Math.round(2 * Math.PI * outer * 0.7 / 80.0));
        int dark = scale(tint, 0.85);
        double a = A_WALL * fade * Math.min(1, p.reach * 8);
        double[][] x = new double[4][n + 1], z = new double[4][n + 1], y = new double[4][n + 1];
        for (int ring = 0; ring < 4; ring++) {
            for (int j = 0; j <= n; j++) {
                double turn = (double) (j % n) / n;
                double fold = FunnelDeck.folds(seed, turn, WIDTH[ring]);
                double r = (ring == 3 ? throat : outer * WIDTH[ring]) * (1 + FOLD[ring] * fold);
                double ang = 2 * Math.PI * turn + rot;
                double depth = drop * DEPTH[ring] * (1 + (ring == 3 ? 0.13 : 0.48) * fold);
                double v = 1 - depth / h;
                double bend = rope(p) ? ropeBend(h, v, p.time) : 0;
                x[ring][j] = p.cx + ux * lean * v - uz * bend + r * Math.cos(ang);
                z[ring][j] = p.cz + uz * lean * v + ux * bend + r * Math.sin(ang);
                y[ring][j] = ring == 0 ? FunnelDeck.joinY(p) : p.baseY - depth;
            }
        }
        for (int ring = 0; ring < 3; ring++) {
            int c0 = argb(a * OPACITY[ring], dark), c1 = argb(a * OPACITY[ring + 1], dark);
            for (int j = 0; j < n; j++) {
                if (!s.open(WALL)) return;
                double u0 = (double) j * tiles / n, u1 = (double) (j + 1) * tiles / n;
                double v0 = ring * 0.5, v1 = (ring + 1) * 0.5;
                s.put(WALL, x[ring][j], y[ring][j], z[ring][j], u0, v0, c0);
                s.put(WALL, x[ring][j + 1], y[ring][j + 1], z[ring][j + 1], u1, v0, c0);
                s.put(WALL, x[ring + 1][j + 1], y[ring + 1][j + 1], z[ring + 1][j + 1], u1, v1, c1);
                s.put(WALL, x[ring + 1][j], y[ring + 1][j], z[ring + 1][j], u0, v1, c1);
                s.close(WALL);
            }
        }
    }

    private static int scale(int rgb, double k) {
        int out = 0;
        for (int sh = 16; sh >= 0; sh -= 8) out |= Math.max(0, Math.min(255, (int) Math.round((rgb >> sh & 255) * k))) << sh;
        return out;
    }

    /** The debris base: two flared rings of dust at 1.3 and 1.8 rc, 0.15 H high. */
    private static void debris(Params p, Scene s, double h, double fade, int tint, int tier) {
        int n = tier == 0 ? 24 : 16, seg = tier == 0 ? 2 : 1;
        double hf = FarStormScale.horizontalFactor(FarStormScale.factor(Math.hypot(p.cx - p.camX, p.cz - p.camZ)));
        double height = 0.15 * h;
        for (int ring = 0; ring < 2; ring++) {
            double r0 = (ring == 0 ? 1.3 : 1.8) * p.rc * hf;
            int tiles = Math.max(1, (int) Math.round(2 * Math.PI * r0 / 32.0));
            double uOff = frac(p.sense * p.spin * (ring == 0 ? 1.0 : 0.8) / (2 * Math.PI) * tiles);
            for (int k = 0; k < seg; k++) {
                double s0 = (double) k / seg, s1 = (double) (k + 1) / seg;
                double ra = r0 * (1 + 0.35 * s0), rb = r0 * (1 + 0.35 * s1);
                int c0 = argb(A_DEBRIS * fade * (1 - 0.5 * s0), tint), c1 = argb(A_DEBRIS * fade * (1 - 0.5 * s1), tint);
                double v0 = -s0 * height / 32.0 + frac(0.7 * p.time), v1 = -s1 * height / 32.0 + frac(0.7 * p.time);
                for (int j = 0; j < n; j++) {
                    if (!s.open(DEBRIS)) return;
                    double a0 = 2 * Math.PI * j / n, a1 = 2 * Math.PI * (j + 1) / n;
                    double u0 = (double) j * tiles / n + uOff, u1 = (double) (j + 1) * tiles / n + uOff;
                    s.put(DEBRIS, p.cx + ra * Math.cos(a0), groundAt(p, j, n) + s0 * height, p.cz + ra * Math.sin(a0), u0, v0, c0);
                    s.put(DEBRIS, p.cx + ra * Math.cos(a1), groundAt(p, j + 1, n) + s0 * height, p.cz + ra * Math.sin(a1), u1, v0, c0);
                    s.put(DEBRIS, p.cx + rb * Math.cos(a1), groundAt(p, j + 1, n) + s1 * height, p.cz + rb * Math.sin(a1), u1, v1, c1);
                    s.put(DEBRIS, p.cx + rb * Math.cos(a0), groundAt(p, j, n) + s1 * height, p.cz + rb * Math.sin(a0), u0, v1, c1);
                    s.close(DEBRIS);
                }
            }
        }
    }

    /** The dust skirt: a low cone from 1.5 rc (5 blocks up) to 3 rc (at the ground), following the ground at 8 points. */
    private static void skirt(Params p, Scene s, double fade, int tint, int tier) {
        int n = tier == 0 ? 24 : 12;
        double hf = FarStormScale.horizontalFactor(FarStormScale.factor(Math.hypot(p.cx - p.camX, p.cz - p.camZ)));
        double ri = 1.5 * p.rc * hf, ro = 3.0 * p.rc * hf;
        int tiles = Math.max(2, (int) Math.round(2 * Math.PI * (ri + ro) / 2 / 64.0));
        double uOff = frac(p.sense * p.spin * 0.6 / (2 * Math.PI) * tiles);
        int c0 = argb(A_SKIRT * fade, tint), c1 = argb(A_SKIRT * fade * 0.25, tint);
        for (int j = 0; j < n; j++) {
            if (!s.open(SKIRT)) return;
            double a0 = 2 * Math.PI * j / n, a1 = 2 * Math.PI * (j + 1) / n;
            double u0 = (double) j * tiles / n + uOff, u1 = (double) (j + 1) * tiles / n + uOff;
            double g0 = groundAt(p, j, n), g1 = groundAt(p, j + 1, n);
            s.put(SKIRT, p.cx + ri * Math.cos(a0), g0 + 5, p.cz + ri * Math.sin(a0), u0, 0, c0);
            s.put(SKIRT, p.cx + ri * Math.cos(a1), g1 + 5, p.cz + ri * Math.sin(a1), u1, 0, c0);
            s.put(SKIRT, p.cx + ro * Math.cos(a1), g1 + 0.5, p.cz + ro * Math.sin(a1), u1, 1, c1);
            s.put(SKIRT, p.cx + ro * Math.cos(a0), g0 + 0.5, p.cz + ro * Math.sin(a0), u0, 1, c1);
            s.close(SKIRT);
        }
    }

    /** The rain wrap: a slanted-streak cylinder at 1.7 rc, from the ground to 85% of H; drawn only in rain. */
    private static void rain(Params p, Scene s, double h, double fade, int tint) {
        double a = rainWrapAlpha(p.rain) * fade;
        if (!(a > 0.01)) return;
        int n = 16, seg = 4;
        double hf = FarStormScale.horizontalFactor(FarStormScale.factor(Math.hypot(p.cx - p.camX, p.cz - p.camZ)));
        double r = 1.7 * p.rc * hf;
        int tiles = Math.max(2, (int) Math.round(2 * Math.PI * r / 32.0));
        double uOff = frac(p.sense * p.spin * 0.5 / (2 * Math.PI) * tiles);
        double top = 0.85 * h;
        int c = argb(a, scale(tint, 0.95));
        for (int k = 0; k < seg; k++) {
            double y0 = top * k / seg, y1 = top * (k + 1) / seg;
            double v0 = -y0 / 48.0 - frac(1.5 * p.time), v1 = -y1 / 48.0 - frac(1.5 * p.time);
            for (int j = 0; j < n; j++) {
                if (!s.open(RAIN)) return;
                double a0 = 2 * Math.PI * j / n, a1 = 2 * Math.PI * (j + 1) / n;
                double u0 = (double) j * tiles / n + uOff, u1 = (double) (j + 1) * tiles / n + uOff;
                s.put(RAIN, p.cx + r * Math.cos(a0), p.groundY + y0, p.cz + r * Math.sin(a0), u0, v0, c);
                s.put(RAIN, p.cx + r * Math.cos(a1), p.groundY + y0, p.cz + r * Math.sin(a1), u1, v0, c);
                s.put(RAIN, p.cx + r * Math.cos(a1), p.groundY + y1, p.cz + r * Math.sin(a1), u1, v1, c);
                s.put(RAIN, p.cx + r * Math.cos(a0), p.groundY + y1, p.cz + r * Math.sin(a0), u0, v1, c);
                s.close(RAIN);
            }
        }
    }

    /** The ground height at facet {@code j} of {@code n}: the 8 sampled heights interpolated round the axis, or the axis height. */
    static double groundAt(Params p, int j, int n) {
        double f = 8.0 * (j % n) / n;
        int i0 = (int) Math.floor(f) & 7, i1 = (i0 + 1) & 7;
        double a = p.ground8[i0], b = p.ground8[i1];
        if (Double.isNaN(a)) a = p.groundY;
        if (Double.isNaN(b)) b = p.groundY;
        return a + (b - a) * (f - Math.floor(f));
    }
}
