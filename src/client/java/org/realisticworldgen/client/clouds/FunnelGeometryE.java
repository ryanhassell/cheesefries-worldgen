package org.realisticworldgen.client.clouds;

/**
 * Funnel look E (TL-e, concept C): a horn or wedge of nested hard-textured shells (core, body, wisp, sheath), a stepped prism
 * mound for the wall cloud, a bulging soil-coloured dust foot and unfogged far puffs. Pure geometry like {@link FunnelGeometry},
 * whose {@link FunnelGeometry.Scene} it fills; the renderer only uploads the layers.
 *
 * <p>Everything is deterministic from {@code (id, time)}: no random numbers, only hashes, and no allocation per frame (every
 * working array is static; the render thread is the only caller). The colour of a quad is flat: the cloud palette's light
 * ({@link FunnelGeometry.Params#lt}) on the facet normal in four steps, the haze weight toward the fog colour, and one contrast
 * guard factor that pushes the funnel away from the sky behind it. Fades are cluster dissolves (whole quads dropped by hash),
 * never alpha ramps.
 */
public final class FunnelGeometryE {
    /** Extra layers (the first six are {@link FunnelGeometry}'s): core, wisp and sheath shells and the far puffs. */
    public static final int CORE = 6, WISP = 7, SHEATH = 8, PUFF = 9;
    /** Quads a tornado of each tier may cost, for the budget pass. */
    public static final int[] EST = {2000, 900, 300, 130};
    /** Shell parameters: radius factor, facets per tier, segments per tier. */
    private static final int[] BODY_N = {16, 12, 8, 6}, BODY_S = {18, 10, 6, 6};
    private static final double TAU = Math.PI * 2;

    private static final double NECK_DROP = .48;
    private static final int RINGS = 26, FACETS = 26;
    private static final double[] RX = new double[RINGS], RZ = new double[RINGS], RY = new double[RINGS], RS = new double[RINGS];
    private static final double[][] VX = new double[RINGS][FACETS + 1], VZ = new double[RINGS][FACETS + 1];
    private static final double[] LIP_Y = new double[FACETS + 1];
    private static final double[] COS = new double[FACETS + 1], SIN = new double[FACETS + 1];
    // Shared by the render thread, like VX/VZ. A corner has the same
    // illumination on both adjacent facets and both adjacent height spans.
    private static final int[][] VCOLOR = new int[RINGS][FACETS + 1];
    private static final double[] CL = new double[2];
    private static final double[] VREF = new double[3];
    private static final double[] EX = {-1, 1, 1, -1}, EZ = {-1, -1, 1, 1};
    private static final int[][] COLS = new int[40][40], COLU = new int[40][40];

    /** Per-build state. */
    private static double gf = 1, gadd, fogR, fogG, fogB, pxr, hazeW, ux, uz, yF, hh, sLo, seedPhase, sg, lowBend;
    private static double neckGrowth;
    private static long seed;
    private static int sense = 1, ef;
    /** Diagnostics of the last built tornado: the mean funnel luma after guard, the backdrop luma, the guard factor. */
    public static double lastLuma, lastBackdrop, lastGuard = 1, lastRimDrop;

    private FunnelGeometryE() {}

    // ---------------------------------------------------------------------------------------------------- tiers and laws

    /** Detail tier by axis distance: under 400, 400 to 1,000, 1,000 to 3,000, beyond (4 past 15 km). */
    public static int tierOf(double d) {
        if (d < 400) return 0;
        if (d < 1_000) return 1;
        if (d < 3_000) return 2;
        return d < FunnelGeometry.VISIBLE ? 3 : 4;
    }

    /**
     * Tiers for tornadoes sorted nearest first (look E, TL-e): each takes the finer of its distance tier and the first tier that
     * fits the quads the nearer ones left, and at most four keep tier 0 or 1. A budget overrun drops detail, not the silhouette.
     */
    public static void assignTiers(double[] dist, int n, int[] tier) {
        int budget = FunnelGeometry.MAX_QUADS, near = 0;
        for (int i = 0; i < n; i++) {
            int t = tierOf(dist[i]);
            if (t <= 1 && ++near > 4) t = 2;
            while (t < 3 && EST[t] > budget) t++;
            if (t <= 3) budget -= EST[t];
            tier[i] = t;
        }
    }

    /** EF rating from the peak wind, m/s (EF1 from 38, EF2 50, EF3 62, EF4 75, EF5 90). */
    public static int ef(double vmax) {
        return vmax < 38 ? 0 : vmax < 50 ? 1 : vmax < 62 ? 2 : vmax < 75 ? 3 : vmax < 90 ? 4 : 5;
    }

    /**
     * The funnel's drawn height, blocks above the ground to the cloud base the deck is drawn at. The simulation's cell base IS the base of
     * the storm volume and its deck ({@code StormVolume.of(cell)} holds {@code cell.baseY()} unchanged), so the funnel ends exactly at
     * the deck: it is never drawn through or above it (a forced floor of 190 blocks did that, over a real base of 120 to 179). The squat
     * look of a low base is cured by {@link #visibleRc}'s aspect law, which thins the neck, not by a taller funnel. A NaN base is a
     * typical supercell base, 120 blocks.
     */
    public static final double VISUAL_BASE_MIN = 20;

    public static double visualHeight(double baseY, double groundY) {
        double h = baseY - groundY;
        return Double.isNaN(h) ? 120 : Math.max(VISUAL_BASE_MIN, h);
    }

    /** Largest half-width of a debris piece at distance {@code d} from the camera: 0.07 d + 0.04, never over 6 blocks, so no piece covers a screen. */
    public static double particleHalfCap(double d) {
        return Math.min(6.0, 0.07 * Math.max(0, d) + 0.04);
    }

    /** Least drawn height over width of the neck: 4 for the ropes and horns (EF0-2), 2.5 for EF3, 1.5 for the wedges (EF4-5). */
    public static double minAspect(int ef) {
        return ef <= 2 ? 4.0 : ef == 3 ? 2.5 : 1.5;
    }

    /**
     * The VISIBLE core radius: the damage radius {@code rc} clamped by the screen law (never wider than 40 percent of the height) and by the
     * aspect law (the neck's width at the top, {@code 2 * rcv * neck}, at most {@code 0.85 H / minAspect}: 0.85 H is the funnel's drawn
     * length, under the mound). The height is the BODY's, from the foot: a far foot projected onto the drawn terrain edge stands far under
     * the ground estimate and the body is as tall as that foot is low (TL-r5b: measuring it from the estimate made every far EF a thin rope).
     */
    public static double rcv(FunnelGeometry.Params p) {
        return visibleRc(p.rc, p.baseY, p.groundY, p.vmax, p.kind, p.stage);
    }

    /**
     * The ground the funnel's DUST CUP and puffs are measured from: the un-projected ground estimate (NaN {@code shapeGroundY}:
     * {@code groundY}). A far foot is projected onto the drawn terrain edge and can sit hundreds of blocks under that estimate
     * ({@code groundY} is then that foot, TL-r4). The BODY (neck taper, rings, aspect law) and the mound stand on the foot so the funnel stays
     * a wedge from the cloud to the edge line (TL-r4), but the cup is footHeight(estimate), not 0.4 of the projected height, a 200 block bowl.
     */
    public static double shapeGround(FunnelGeometry.Params p) {
        return Double.isNaN(p.shapeGroundY) ? p.groundY : Math.max(p.groundY, p.shapeGroundY);
    }

    /** Legacy callers do not specify whether the ground is measured or projected. */
    public static void fillShape(FunnelGeometry.Params p, double footY, double groundY, double simBaseY, double deckBaseY, boolean lookE) {
        fillShape(p, footY, groundY, simBaseY, deckBaseY, 3);
    }

    /**
     * Fills the shape inputs of {@code p} the way the renderer does for one tornado record: the foot (projected onto the drawn edge), the
     * un-projected ground estimate and the visual cloud base. Pure, so the renderer and the tests build the same Params.
     *
     * @param footY     the foot, the {@code FunnelFoot} result (at or under the estimate)
     * @param groundY   the un-projected ground estimate
     * @param simBaseY  the simulation's absolute cell base
     * @param deckBaseY the drawn deck's base, NaN for none
     * @param groundSrc source of the height, zero for a loaded axis (see {@link FunnelFoot.Result})
     */
    public static void fillShape(FunnelGeometry.Params p, double footY, double groundY, double simBaseY, double deckBaseY, int groundSrc) {
        p.groundY = footY;
        p.shapeGroundY = groundY;
        // A local peak can rise through a valid regional base. Let the normal deck clearance
        // follow that peak instead of switching to the 120-block missing-height fallback.
        boolean known = Double.isFinite(simBaseY) && (simBaseY > groundY || (groundSrc == 0 && simBaseY > 0));
        p.baseY = FunnelDeck.top(known ? simBaseY : groundY + 120, shapeGround(p), deckBaseY);
    }

    /**
     * {@link #rcv} from its raw inputs, so the debris particles orbit the radius the funnel is drawn with (base and ground are the
     * visual ones, see {@link #visualHeight}).
     */
    public static double visibleRc(double rc, double baseY, double groundY, double vmax, int kind, int stage) {
        double h = Math.max(20, baseY - groundY);
        // A thinning tornado keeps the mature aspect cap. Relaxing it at rope-out
        // can triple the core and dust radius just as the wind starts to fall.
        boolean useRopeNeck = kind == FunnelGeometry.KIND_LANDSPOUT
                || (kind != FunnelGeometry.KIND_TORNADO && stage == FunnelGeometry.ROPE_STAGE);
        double neck = (useRopeNeck ? 0.35 : 1.15) * 1.1;
        double byAspect = 0.85 * h / (2 * neck * minAspect(ef(vmax)));
        return Math.min(Math.min(rc, 0.4 * h), byAspect);
    }

    /**
     * The pixel-minimum half-width of a ring {@code dk} blocks from the camera (a ring is never thinner than 4 pixels of this
     * screen), capped so the funnel of drawn height {@code hh} stays at least {@link #minAspect} times as tall as it is wide: a far
     * funnel fades to a thin line rather than to a saucer.
     */
    public static double pixelHalf(double dk, double pxr, int n, double hh, int ef) {
        double wide = dk * pxr / 2 / Math.cos(Math.PI / n);
        return Math.min(wide, hh / (2 * minAspect(ef)));
    }

    public static double rvis(FunnelGeometry.Params p, double s) {
        boolean rope = p.kind == FunnelGeometry.KIND_LANDSPOUT || p.stage == FunnelGeometry.ROPE_STAGE;
        double form = hash(p.id, 73, 17, 5);
        double g = rope ? 0.12 : 0.21 + 0.21 * form, t = rope ? 0.35 : 1.15;
        int e = ef(p.vmax);
        // A broad foot carries farther up the column. The same seeded shape follows
        // the vortex through all detail levels, with both endpoint radii fixed.
        double pw;
        if (rope) pw = 1.0;
        else if (p.kind == FunnelGeometry.KIND_TORNADO) pw = (e <= 2 ? 2.2 : e == 3 ? 1.8 : 1.4) + .4 * (.5 - form);
        else pw = (e <= 2 ? 2.35 : e == 3 ? 1.80 : 1.35) + .72 * form;
        double r = rcv(p) * (g + (t - g) * Math.pow(Math.max(0, Math.min(1, s)), pw));
        if (rope && p.kind == FunnelGeometry.KIND_TORNADO) r *= .6 + .4 * Math.clamp(p.windFactor, 0, 1);
        if (p.kind == FunnelGeometry.KIND_WATERSPOUT) r *= 0.6;
        return r;
    }

    /** Dust foot height: at least 16 blocks and ten above the canopy, so the foot shows from inside a forest. */
    public static double footHeight(FunnelGeometry.Params p, double h) {
        int e = ef(p.vmax);
        return Math.min(0.4 * h, Math.max(Math.max(16, p.canopy + 10), (0.17 + 0.05 * e) * h));
    }

    /** The mound's reach (blocks), halved for a landspout. */
    public static double moundRadius(FunnelGeometry.Params p) {
        double r = Math.max(50, Math.min(220, 2.4 * rcv(p)));
        return p.kind == FunnelGeometry.KIND_LANDSPOUT ? r * 0.5 : r;
    }

    /** The mound's lowering below the parent base: {@code (0.18 + 0.03 EF) H}. */
    public static double moundDrop(FunnelGeometry.Params p, double h) {
        double d = Math.min(0.45 * h, Math.max((0.18 + 0.03 * ef(p.vmax)) * h, 0.45 * moundRadius(p)));
        return p.kind == FunnelGeometry.KIND_LANDSPOUT ? d * 0.4 : p.kind == FunnelGeometry.KIND_WATERSPOUT ? d * 0.6 : d;
    }

    // ---------------------------------------------------------------------------------------------------- hashes and noise

    public static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }

    /** A hash in [0, 1) of a seed and three integers. */
    public static double hash(long sd, int a, int b, int c) {
        long h = mix(sd ^ (a * 0x9E3779B97F4A7C15L) ^ mix(b * 0xC2B2AE3D27D4EB4FL + c));
        return (h >>> 11) * (1.0 / (1L << 53));
    }

    /** Periodic value noise in [-1, 1]: {@code period} cells round in x. */
    static double vn(long sd, double x, double y, int period) {
        int xi = (int) Math.floor(x), yi = (int) Math.floor(y);
        double fx = x - xi, fy = y - yi;
        fx = fx * fx * (3 - 2 * fx);
        fy = fy * fy * (3 - 2 * fy);
        int x0 = Math.floorMod(xi, period), x1 = Math.floorMod(xi + 1, period);
        double a = hash(sd, x0, yi, 7), b = hash(sd, x1, yi, 7), c = hash(sd, x0, yi + 1, 7), d = hash(sd, x1, yi + 1, 7);
        return (a + (b - a) * fx + (c - a) * fy + (a - b - c + d) * fx * fy) * 2 - 1;
    }

    private static int modulate(int rgb, double factor) {
        int r = Math.min(255, (int) ((rgb >> 16 & 255) * factor));
        int g = Math.min(255, (int) ((rgb >> 8 & 255) * factor));
        int b = Math.min(255, (int) ((rgb & 255) * factor));
        return (r << 16) | (g << 8) | b;
    }

    private static double frac(double v) {
        return v - Math.floor(v);
    }

    // ---------------------------------------------------------------------------------------------------- colour

    /** Flat colour of a surface: albedo times the palette light on a normal, four steps round, haze, guard, channels snapped to 4. */
    private static int shade(FunnelGeometry.Params p, double albedo, double nx, double ny, double nz, double rim) {
        double[] lt = p.lt;
        double nl = nx * lt[10] + ny * lt[11] + nz * lt[12];
        double k = Math.max(0, Math.min(1, (nl + 0.35) / 1.35));
        k = Math.round(k * 3) / 3.0;
        int out = 0;
        for (int c = 0; c < 3; c++) {
            double v = albedo * (0.5 * lt[3 + c] + 0.55 * lt[c] * k + 0.3 * lt[6 + c] * (1 - k)) + rim * 0.06 * lt[9];
            double fog = c == 0 ? fogR : c == 1 ? fogG : fogB;
            v = (v + (fog - v) * hazeW) * gf + gadd;
            int q = Math.max(0, Math.min(255, (int) Math.round(v * 255))) & ~3;
            out = out << 8 | q;
        }
        return out;
    }

    private static double luma(double r, double g, double b) {
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    /** Sets the per-tornado state: the fog colour, the haze weight, and the contrast guard factor from a mid-grey funnel against the backdrop. */
    private static void prepare(FunnelGeometry.Params p) {
        pxr = p.pxRad * new double[] {1.0, 1.5, 2.0, 2.8}[Math.max(0, Math.min(3, p.tier))];
        fogR = (p.hazeRgb >> 16 & 255) / 255.0;
        fogG = (p.hazeRgb >> 8 & 255) / 255.0;
        fogB = (p.hazeRgb & 255) / 255.0;
        hazeW = Math.max(0, Math.min(1, p.hazeW));
        gf = 1;
        double[] lt = p.lt;
        for (int c = 0; c < 3; c++) {
            double r = 0.72 * (0.5 * lt[3 + c] + 0.55 * lt[c] * 0.5 + 0.3 * lt[6 + c] * 0.5);
            double fog = c == 0 ? fogR : c == 1 ? fogG : fogB;
            VREF[c] = Math.min(1, r + (fog - r) * hazeW);
        }
        // The dark storm base sets a common floor for the deck and the shadow fill in its hanging folds.
        double floor = 0.34 - 0.25 * Math.clamp(p.night, 0, 1);
        for (int c = 0; c < 3; c++) {
            double cloud = (p.cloudRgb >> (16 - 8 * c) & 255) / 255.0;
            double ambient = 0.85 * (lt[3 + c] + 0.5 * lt[6 + c]) * cloud;
            DECK[c] = Math.max(floor, ambient);
            // Dim parents need less reflected light on the shoulder. Keep
            // direct light, the night floor and flash response intact.
            double fillFloor = floor;
            if (p.kind == FunnelGeometry.KIND_TORNADO && p.tier < 3) {
                fillFloor -= Math.min(.30 * (floor - .09), Math.max(0, .18 - ambient));
            }
            DECK_FILL[c] = Math.max(fillFloor, DECK[c] * CloudPalette.faceFactor(CloudPalette.FACE_NORTH));
        }
        double ref = luma(VREF[0], VREF[1], VREF[2]), b = p.backdrop, delta = p.guardDelta;
        double target = ref;
        if (Math.abs(ref - b) < delta) target = b > 0.45 ? b - delta : b + delta;
        target = Math.max(b < 0.05 ? 0.17 : 0.10, target);
        // darker: scale (a bright funnel on a bright sky); lighter: add a grey lift (a black funnel in a black night)
        gadd = 0;
        gf = 1;
        if (target < ref) gf = Math.max(0.2, target / Math.max(1e-4, ref));
        else gadd = target - ref;
        lastLuma = Math.min(1, ref * gf + gadd);
        lastBackdrop = b;
        lastGuard = gf;
    }

    private static int argb(double alpha, int rgb) {
        return (int) Math.round(255 * Math.max(0, Math.min(1, alpha))) << 24 | (rgb & 0xFFFFFF);
    }

    // ---------------------------------------------------------------------------------------------------- build

    /** The far proxy is flat. During its range fade use the identical e_flat
     * texture on the blended wisp layer, so the depth cutout cannot pop at 35%.
     * No extra geometry. Keep other tornadoes in this scene on their own layers. */
    public static void build(FunnelGeometry.Params p, FunnelGeometry.Scene s, boolean fading) {
        if (!fading || p.tier != 3 || !(p.alpha > 0)) {
            build(p, s);
            return;
        }
        var solid = s.layers[FunnelGeometry.WALL];
        s.layers[FunnelGeometry.WALL] = s.layers[WISP];
        try {
            build(p, s);
        } finally {
            s.layers[FunnelGeometry.WALL] = solid;
        }
    }

    /** Appends one tornado's quads to {@code s} (look E). Nothing for tier 4, a fully faded tornado or beyond 15 km. */
    public static void build(FunnelGeometry.Params p, FunnelGeometry.Scene s) {
        build(p, s, 0);
    }

    /** Join the rotating lowering to a higher local deck without stretching a mature funnel. */
    public static void build(FunnelGeometry.Params p, FunnelGeometry.Scene s, double rise) {
        if (p.tier > 3 || !(p.alpha > 0)) return;
        double dist = Math.hypot(p.cx - p.camX, p.cz - p.camZ);
        double fade = FunnelGeometry.distanceFade(dist) * p.alpha;
        if (!(fade > 0.004)) return;
        s.camera(p.camX, p.camY, p.camZ, p.depthFar);
        s.lookE = true;
        prepare(p);
        double occl = Math.max(FunnelGeometry.OCCLUSION_FLOOR, FunnelGeometry.rainOcclusion(p.rain, Math.min(1, dist / 2_000.0)));
        fade *= occl;
        seed = mix(p.id * 0x9E3779B97F4A7C15L + 12345);
        seedPhase = hash(seed, 1, 0, 0) * TAU;
        sense = p.sense >= 0 ? 1 : -1;
        ef = ef(p.vmax);
        int tier = Math.max(0, p.tier);
        sg = shapeGround(p);
        // The foot projection can lengthen the funnel but cannot deepen a lowering in the parent cloud.
        double h = Math.max(20, p.baseY - p.groundY);
        double drop = moundDrop(p, Math.max(20, p.baseY - sg));
        double reach = Math.max(0, Math.min(1, p.reach));
        // The wall writes depth. An opacity-only ramp hides it below the cutout
        // threshold, then reveals the whole footprint at once. Grow it from the
        // join instead, using the same reach for the neck and the wall.
        double growth = 1;
        if (tier < 3 && p.kind == FunnelGeometry.KIND_TORNADO && p.stage == FunnelGeometry.FORMING && reach < .125) {
            double t = Math.min(1, (.125 - reach) / (.125 - .02));
            growth = 1 - t * t * t;
        }
        // Condensation gathers in the middle first. The narrow tip trails the
        // expanding wall, including on tiers with a smaller wall footprint.
        neckGrowth = growth * (.7 + .3 * growth);
        double join = FunnelDeck.joinY(p);
        if (growth < 1) join = p.baseY + growth * (join - p.baseY);
        // Exaggeration above the storm base must never stretch the neck up through it.
        yF = Math.min(p.baseY, join - NECK_DROP * drop * growth);
        // A forming knot starts under the sheet. As it descends, transfer the
        // lift into the upper terraces, leaving the full-length neck and foot alone.
        if (p.kind != FunnelGeometry.KIND_TORNADO || tier >= 3) rise = 0;
        double knot = rise * (1 - growth);
        join += knot;
        yF += knot;
        hh = Math.max(10, yF - p.groundY);
        double sp = Math.hypot(p.vx, p.vz);
        ux = sp > 1e-6 ? p.vx / sp : 1;
        uz = sp > 1e-6 ? p.vz / sp : 0;
        // A moving vortex can curve back above its point of contact. Limit the
        // bend on short columns and let it vanish as the heading becomes uncertain.
        lowBend = p.kind == FunnelGeometry.KIND_TORNADO && p.stage != FunnelGeometry.ROPE_STAGE
                ? Math.min(.26 * rcv(p), .04 * hh) * sp / Math.hypot(sp, 2) : 0;
        sLo = Math.max(0, 1 - reach);
        double wallAlpha = growth < 1 ? .6 + .4 * growth : Math.min(1, reach * 8);
        if (reach >= 0.02 && growth > 0) mound(p, s, drop, fade * wallAlpha, tier, growth, join, rise * growth);
        if (tier == 3) {
            far(p, s, fade);
        } else {
            boolean rope = p.kind == FunnelGeometry.KIND_LANDSPOUT || p.stage == FunnelGeometry.ROPE_STAGE;
            if (reach >= 0.02) {
                if (rope) {
                    // The rope texture is mostly transparent. Keep a narrow column of condensation
                    // inside a live landspout, then leave only wisps when it starts to dissipate.
                    if (p.kind == FunnelGeometry.KIND_LANDSPOUT && p.stage != FunnelGeometry.ROPE_STAGE) {
                        shell(p, s, CORE, tier, 0.72, 8, 14, 0.06, 1.2, 0.16, 0.72, fade * 0.80,
                                0, 0.08, 1, 3, FunnelGeometry.BAND_TILE, 0);
                    }
                    shell(p, s, FunnelGeometry.ROPE, tier, 1.0, 8, 14, 0.10, 1.0, 0.1, 0.8, fade, 0, 0.3, 1, 2, FunnelGeometry.ROPE_TILE, 0);
                } else {
                    int n = BODY_N[tier], sg = BODY_S[tier];
                    if (tier <= 1) shell(p, s, CORE, tier, 0.62, Math.max(8, n * 3 / 4), sg, 0.06, 1.6, 0.25, 0.50, fade, 0, 0, 1, 3, FunnelGeometry.BAND_TILE, 0);
                    shell(p, s, FunnelGeometry.BAND, tier, 0.85, n, sg, 0.12, 1.0, 0.15, 0.72, fade, 0, 0, 1, 4, FunnelGeometry.BAND_TILE, 0);
                    shell(p, s, WISP, tier, 1.0, n + 4 - (tier >= 2 ? 4 : 0), sg, 0.31, 0.7, 0.10, 0.76, fade * 0.95, 0, 0, 1, 5, FunnelGeometry.BAND_TILE, 0.35);
                    if (tier <= 1 && ef >= 2) shell(p, s, SHEATH, tier, 1.12, 16 - 4 * tier, 6 - 2 * tier, 0.18, 0.55, 0.30, 0.9, fade * 0.75, 0, 0, 0.4, 6, FunnelGeometry.BAND_TILE, 0.0);
                    if (tier == 0 && ef >= 4) shell(p, s, SHEATH, tier, 1.3, 20, 8, 0.25, 0.4, -0.05, 0.9, fade * 0.45, 0, 0, 0.6, 7, FunnelGeometry.BAND_TILE, 0.3);
                }
            }
            double hc = Math.max(20, p.baseY - sg);
            foot(p, s, hc, fade, tier);
            puffs(p, s, hc, fade, tier);
        }
        if (tier == 0) rain(p, s, h, fade);
    }

    /** The centre line at height fraction {@code sv}: lean, an S-curve across the motion and a foot that wanders; into CL. */
    private static void centre(FunnelGeometry.Params p, double sv, int ringIndex) {
        double sp = Math.hypot(p.vx, p.vz);
        boolean rope = p.kind == FunnelGeometry.KIND_LANDSPOUT || p.stage == FunnelGeometry.ROPE_STAGE;
        double lean = 0.25 * hh * Math.min(2, sp / 15.0) * Math.pow(sv, 1.3);
        // Slow, correlated drift through the column, anchored at the
        // surface and at the lowering. Decaying ropes bend more strongly.
        double bow = sv * (1 - sv) * 4;
        double cross = vn(seed, 3 + sv * 1.6, p.time * .054, 8);
        double down = vn(seed + 1, 2 + sv * 2, p.time * .038, 8);
        double sCurve = (rope ? 1.35 : .62) * rcv(p) * bow * cross;
        lean += .21 * rcv(p) * bow * down;
        if (lowBend > 0 && sv > 0 && sv < .36) {
            // All shells follow the same turn in the direction of rotation.
            // Ease to zero slope at both ends, using the column's slow drift.
            double t = sv / .36;
            double arc = 4 * t * (1 - t);
            double turn = lowBend * arc * arc * (.8 + .2 * down);
            lean -= .4 * turn;
            sCurve += sense * .9 * turn;
        }
        // Wall and neck share the airborne anchor. Zero displacement and
        // zero slope at the foot keep ground contact and dust on the track.
        double lift = sv * sv * (3 - 2 * sv);
        RX[ringIndex] = p.cx + ux * lean - uz * sCurve + lift * p.rootX;
        RZ[ringIndex] = p.cz + uz * lean + ux * sCurve + lift * p.rootZ;
        // the whole body, tapering from the cloud, stands on the foot (projected onto the drawn edge for a far funnel)
        RY[ringIndex] = p.groundY + sv * hh;
    }

    /** Visible: camera side of a facet (or the camera inside the radius). */
    private static boolean facing(FunnelGeometry.Params p, double cx, double cz, double nxx, double nzz, double r) {
        double dx = p.camX - cx, dz = p.camZ - cz;
        if (dx * dx + dz * dz < r * r) return true;
        return nxx * dx + nzz * dz > -0.25 * r;
    }

    /**
     * One noise-displaced shell of {@code n} facets and {@code seg} rings from {@code max(sMin, reach)} to {@code sMax}. {@code holes}
     * is the share of facets seen edge-on that are dropped (a ragged silhouette). Back facets are never emitted.
     */
    private static void shell(FunnelGeometry.Params p, FunnelGeometry.Scene s, int layer, int tier, double radMul, int n, int seg,
                              double amp, double spinK, double rise, double albedo, double alpha, double sMin, double dissolveBot,
                              double sMax, int salt, double tileAround, double holes) {
        n = Math.min(n, FACETS - 1);
        seg = Math.min(seg, RINGS - 2);
        double s0 = Math.max(sMin, sLo);
        if (s0 >= sMax - 0.02) return;
        double dist = Math.hypot(p.cx - p.camX, p.cz - p.camZ);
        double theta = sense * spinK * p.spin;
        long sd = seed + salt * 977L;
        boolean sheath = layer == SHEATH;
        // Let dense strands of the outer band reach into the lowering. Bound the stretch
        // by both the parent cloud and the visible column, including during formation.
        // The radius cap keeps narrow, fast-spinning funnels from flicking up and down.
        double lift = layer == FunnelGeometry.BAND && p.kind == FunnelGeometry.KIND_TORNADO
                ? Math.min(Math.max(0, p.baseY - yF), Math.min(.075 * hh * (1 - s0), .36 * Math.max(0, p.rc))) : 0;
        int lipRing = lift > 0 ? seg : -1;
        // The upper band meets the hanging folds at 48% of the wall drop. Sample
        // their light once, including the same flash and haze as the mound.
        boolean neck = layer == FunnelGeometry.BAND && p.kind == FunnelGeometry.KIND_TORNADO;
        int wall = neck ? baseShade(p, CloudPalette.faceFactor(CloudPalette.FACE_DOWN),
                FunnelDeck.ambientFill(NECK_DROP, 1)) : 0;
        for (int k = 0; k <= seg; k++) {
            double sv = s0 + (sMax - s0) * k / seg;
            centre(p, sv, k);
            RS[k] = sv;
            double r = rvis(p, sv) * radMul;
            // Follow the visible length, leaving the tip distinct even at first condensation.
            double contact = neck ? Math.max(0, 4.0 * k / seg - 3) : 0;
            double fill = .72 * contact * contact * (3 - 2 * contact);
            if (sheath) {
                double b = 1 - Math.min(1, sv / sMax);
                r *= 1 + 0.6 * b * b;
            }
            // Wisps used to be widest at the same vertices where they were
            // brightest and most opaque. Tuck the upper fringe into the throat.
            double tuck = layer == WISP && p.kind == FunnelGeometry.KIND_TORNADO
                    ? Math.clamp((sv - .36) * 4, 0, 1) : 0;
            double dk = Math.sqrt((RX[k] - p.camX) * (RX[k] - p.camX) + (RY[k] - p.camY) * (RY[k] - p.camY) + (RZ[k] - p.camZ) * (RZ[k] - p.camZ));
            // Grow the pixel minimum too, so the first ring cannot outsize its wall.
            r = neckGrowth * Math.max(r, pixelHalf(dk, pxr, n, hh, ef));
            for (int j = 0; j <= n; j++) {
                double a = TAU * (j % n) / n;
                // Follow the same rising eddy across rings. A fixed angular
                // period avoids the horizontal seams of retiling each ring.
                double turn = (a + theta * .58) / TAU - sense * sv * .84;
                double height = sv * 3.2 - .065 * p.time;
                double plume = vn(sd, turn * 4, height, 4);
                double strand = vn(sd + 1, turn * 7, height * 2.7, 7);
                double noise = .72 * plume + .28 * strand;
                if (k == lipRing) {
                    // Reuse the same rotating eddies and the wraparound sample at j == n.
                    double w = .5 + .20 * plume + .30 * strand;
                    LIP_Y[j] = RY[k] + lift * w * w * (3 - 2 * w);
                }
                double edge = layer == WISP || layer == FunnelGeometry.ROPE ? .40 : .26;
                double density = .5 + .5 * noise;
                double brightness = albedo * (.74 + edge * noise - .28 * sv * sv);
                double opacity = layer == WISP ? .82 * density * density
                        : sheath ? .46 * density : layer == FunnelGeometry.ROPE ? .36 + .56 * density
                        : layer == CORE ? .96 : .71 + .25 * density;
                double top = Math.max(0, (sv - .76) / .24);
                if (sheath) opacity *= 1 - sv / sMax;
                if (layer == WISP) opacity *= (1 - top) * (1 - .35 * tuck * density);
                if (sLo > 0 && !sheath) opacity *= Math.min(1, .34 + 6 * (sv - sLo));
                // Keep the directional shading visible under heavy cloud,
                // where the ambient contrast guard flattens the palette.
                double light = .94 + .19 * noise + .12 * Math.cos(a - seedPhase) - .27 * top;
                if (layer == WISP) light += .37 * density;
                int rgb = shade(p, brightness, Math.cos(a) * .94, .35, Math.sin(a) * .94, 0);
                rgb = modulate(rgb, light);
                if (fill > 0) {
                    int mixed = 0;
                    for (int shift = 0; shift <= 16; shift += 8) {
                        int channel = rgb >> shift & 255;
                        mixed |= (int) Math.round(channel + fill * ((wall >> shift & 255) - channel)) << shift;
                    }
                    rgb = mixed;
                }
                VCOLOR[k][j] = argb(alpha * opacity, rgb);
                double rr = r * (1 + 1.42 * amp * noise);
                if (tuck > 0) rr -= tuck * r * (.07 + .30 * Math.max(0, noise));
                if (!sheath && layer != CORE) {
                    double skirt = Math.max(0, 1 - sv * 5);
                    rr *= 1 + .65 * skirt * skirt;
                }
                if (!sheath) rr *= 1 + .32 * top * top;
                VX[k][j] = RX[k] + rr * Math.cos(a);
                VZ[k][j] = RZ[k] + rr * Math.sin(a);
            }
        }
        double riseV = frac(rise * p.time);
        for (int k = 0; k < seg; k++) {
            double sMid = 0.5 * (RS[k] + RS[k + 1]);
            double dis = sMid > 0.88 * sMax ? (sMid - 0.88 * sMax) / (0.12 * sMax) : 0;
            if (dissolveBot > 0 && sMid < s0 + dissolveBot * (sMax - s0)) dis = Math.max(dis, 1 - (sMid - s0) / (dissolveBot * (sMax - s0)));
            double rMid = 0.5 * (Math.hypot(VX[k][0] - RX[k], VZ[k][0] - RZ[k]) + Math.hypot(VX[k + 1][0] - RX[k + 1], VZ[k + 1][0] - RZ[k + 1]));
            int tiles = Math.max(2, (int) Math.round(TAU * rMid / tileAround));
            double uOff = frac(sense * theta / TAU * tiles) ;
            double slant = sense * ((RY[k] - p.groundY) / FunnelGeometry.TILE_UP * 64) / (3.5 * 32);
            double slant1 = sense * ((RY[k + 1] - p.groundY) / FunnelGeometry.TILE_UP * 64) / (3.5 * 32);
            double v0 = -(RY[k] - p.groundY) / FunnelGeometry.TILE_UP + riseV, v1 = -(RY[k + 1] - p.groundY) / FunnelGeometry.TILE_UP + riseV;
            for (int j = 0; j < n; j++) {
                double am = TAU * (j + 0.5) / n;
                double nxx = Math.cos(am), nzz = Math.sin(am);
                double mx = 0.5 * (VX[k][j] + VX[k][j + 1]), mz = 0.5 * (VZ[k][j] + VZ[k][j + 1]);
                double r = Math.hypot(mx - RX[k], mz - RZ[k]);
                if (!facing(p, RX[k], RZ[k], nxx, nzz, r)) continue;
                if (dis > 0 && layer == WISP && hash(sd, j, k, 1) < dis) continue;
                if (holes > 0) {
                    double dx = p.camX - mx, dz = p.camZ - mz, dl = Math.hypot(dx, dz);
                    double edge = dl > 1e-6 ? Math.abs((nxx * dx + nzz * dz) / dl) : 1;
                    if (edge < 0.3 && hash(sd, j, k, 99) < holes) continue;
                }
                if (!s.open(layer)) return;
                double u0 = (double) j * tiles / n + uOff + slant, u1 = (double) (j + 1) * tiles / n + uOff + slant;
                double u2 = (double) (j + 1) * tiles / n + uOff + slant1, u3 = (double) j * tiles / n + uOff + slant1;
                s.put(layer, VX[k][j], RY[k], VZ[k][j], u0, v0, VCOLOR[k][j]);
                s.put(layer, VX[k][j + 1], RY[k], VZ[k][j + 1], u1, v0, VCOLOR[k][j + 1]);
                s.put(layer, VX[k + 1][j + 1], k + 1 == lipRing ? LIP_Y[j + 1] : RY[k + 1], VZ[k + 1][j + 1], u2, v1, VCOLOR[k + 1][j + 1]);
                s.put(layer, VX[k + 1][j], k + 1 == lipRing ? LIP_Y[j] : RY[k + 1], VZ[k + 1][j], u3, v1, VCOLOR[k + 1][j]);
                s.close(layer);
            }
        }
    }

    /** Tier 3 (3 to 15 km): six flat facets in three bands and a dark core strip, true height; untextured (the flat tile). */
    private static void far(FunnelGeometry.Params p, FunnelGeometry.Scene s, double fade) {
        int n = 6, seg = 6;
        double reach = Math.max(0, Math.min(1, p.reach));
        if (reach < 0.02) return;
        double s0 = sLo;
        for (int pass = 0; pass < 2; pass++) {
            double radMul = pass == 0 ? 1.0 : 0.55;
            double albedo = pass == 0 ? 0.74 : 0.42;
            for (int k = 0; k <= seg; k++) {
                double sv = s0 + (1 - s0) * k / seg;
                centre(p, sv, k);
                RS[k] = sv;
                double r = rvis(p, sv) * radMul;
                double dk = Math.sqrt((RX[k] - p.camX) * (RX[k] - p.camX) + (RY[k] - p.camY) * (RY[k] - p.camY) + (RZ[k] - p.camZ) * (RZ[k] - p.camZ));
                r = Math.max(r, pixelHalf(dk, pxr, n, hh, ef));
                for (int j = 0; j <= n; j++) {
                    double a = TAU * (j % n) / n + 0.3;
                    VX[k][j] = RX[k] + r * Math.cos(a);
                    VZ[k][j] = RZ[k] + r * Math.sin(a);
                }
            }
            for (int k = 0; k < seg; k++) {
                for (int j = 0; j < n; j++) {
                    double am = TAU * (j + 0.5) / n + 0.3, nxx = Math.cos(am), nzz = Math.sin(am);
                    double mx = 0.5 * (VX[k][j] + VX[k][j + 1]), mz = 0.5 * (VZ[k][j] + VZ[k][j + 1]);
                    if (!facing(p, RX[k], RZ[k], nxx, nzz, Math.hypot(mx - RX[k], mz - RZ[k]))) continue;
                    if (!s.open(FunnelGeometry.WALL)) return;
                    int c = argb(fade, shade(p, albedo, nxx * 0.94, 0.35, nzz * 0.94, 0));
                    s.put(FunnelGeometry.WALL, VX[k][j], RY[k], VZ[k][j], 0.5, 0.5, c);
                    s.put(FunnelGeometry.WALL, VX[k][j + 1], RY[k], VZ[k][j + 1], 0.5, 0.5, c);
                    s.put(FunnelGeometry.WALL, VX[k + 1][j + 1], RY[k + 1], VZ[k + 1][j + 1], 0.5, 0.5, c);
                    s.put(FunnelGeometry.WALL, VX[k + 1][j], RY[k + 1], VZ[k + 1][j], 0.5, 0.5, c);
                    s.close(FunnelGeometry.WALL);
                }
            }
        }
        foot(p, s, Math.max(20, p.baseY - sg), fade, 3);
        puffs(p, s, Math.max(20, p.baseY - sg), fade, 3);
    }

    // ---------------------------------------------------------------------------------------------------- the wall cloud mound

    /** Mound reach by tier: a far mound must not outweigh the funnel under it (no saucer, no lens). */
    static final double[] MOUND_SCALE = {1.0, 0.7, 0.5, 0.38};

    /** The storm deck's underside colour for this frame (linear): the palette's ambient plus half the bounce, times the vanilla cloud colour. */
    private static final double[] DECK = new double[3], DECK_FILL = new double[3];

    /**
     * Near the deck, applying a second full face shadow to its already dark underside leaves a black collar.
     * Fill that shadow from the same ambient light before flash and haze. The wall writes depth, so grade
     * the colour at the two ends of each step and retain its original coverage.
     */
    private static int baseShade(FunnelGeometry.Params p, double k, double fill) {
        double lift = 1 + 0.9 * Math.max(0, Math.min(1, p.flash));
        double haze = 0.75 * hazeW;
        int out = 0;
        for (int c = 0; c < 3; c++) {
            double fog = c == 0 ? fogR : c == 1 ? fogG : fogB;
            double face = DECK[c] * k;
            face += Math.max(0, DECK_FILL[c] - face) * fill;
            double v = Math.min(1, face * lift + 0.08 * Math.max(0, p.flash));
            v += (fog * 0.8 - v) * haze;
            out = out << 8 | (Math.max(0, Math.min(255, (int) Math.round(v * 255))) & ~3);
        }
        return out;
    }

    // Ease the lowest terraces into the flank below the sheet. Equal levels
    // in neighbouring columns must still meet exactly, even at a T junction.
    private static double underside(int level, int max, double step, double lift) {
        if (lift == 0) return -level * step;
        double t = Math.max(0, 1 - 2.0 * level / max);
        return t * t * (3 - 2 * t) * lift - level * step;
    }

    // A common slope keeps each shared column edge straight, even where a
    // neighbouring terrace cuts across the middle of the edge.
    private static void wallPoint(FunnelGeometry.Scene s, double cx, double cz, double anchor, double slope,
                                  double x, double y, double z, int colour) {
        double out = slope * (y - anchor);
        s.put(FunnelGeometry.WALL, x + (x - cx) * out, y, z + (z - cz) * out, .5, .5, colour);
    }

    /**
     * The wall cloud: a rotating grid of storm-sized prisms hanging from the base. A domed, terraced volume (the columns step down in
     * whole terraces toward the axis, never a one-layer plate), a ragged rim tucked into the deck, and, near the camera, a sparse
     * shelf of one-layer scud round it that fades into the storm base. Coloured from the storm base (fog) colour, never lit like the funnel.
     */
    private static void mound(FunnelGeometry.Params p, FunnelGeometry.Scene s, double drop, double fade, int tier, double growth, double yTop, double rise) {
        double rw = moundRadius(p) * MOUND_SCALE[tier];
        int dd = new int[] {19, 13, 8, 5}[tier];
        double q = 2 * rw / dd, lh = Math.min(q, drop) / 3;
        int lmax = Math.max(3, (int) Math.round(drop / lh));
        int step = Math.max(1, Math.round(lmax / 5f));
        int umax = Math.max(1, (int) Math.round(0.45 * lmax));
        boolean shelf = tier == 0;
        boolean shoulder = tier < 3 && p.kind == FunnelGeometry.KIND_TORNADO;
        double wing = Math.sqrt(.5) / rw;
        double wingX = (seed & 1) == 0 ? wing : -wing, wingZ = (seed & 2) == 0 ? wing : -wing;
        centre(p, 1.0, 0);
        double cx = RX[0], cz = RZ[0];
        double rot = FunnelDeck.rotation(p);
        double cr = Math.cos(rot), sr = Math.sin(rot);
        int half = shelf ? 16 : dd / 2 + 1;
        // The scratch grid is shared across tiers. A previous, larger wall cannot hide this one's sides.
        for (int i = -half; i <= half; i++) {
            COLS[19 - half][20 + i] = COLS[21 + half][20 + i] = 0;
            COLS[20 + i][19 - half] = COLS[20 + i][21 + half] = 0;
        }
        // Visit the axis first, then each half in increasing distance. Both
        // inward neighbours are known before a rim column can be admitted.
        for (int i = 0; i <= 2 * half; i++) {
            int a = i <= half ? i : half - i;
            for (int j = 0; j <= 2 * half; j++) {
                int b = j <= half ? j : half - j;
                double lx = a * q, lz = b * q;
                double rho = Math.hypot(lx, lz) / rw;
                if (rho > (shelf ? 1.63 : 1.45)) {
                    COLS[a + 20][b + 20] = COLU[a + 20][b + 20] = 0;
                    continue;
                }
                double fold = FunnelDeck.folds(seed, Math.atan2(lz, lx) / TAU, rho);
                // Pull one broad fold out along the grid diagonal and gather the
                // return side. Work in the rotating column frame so neighbouring
                // steps still share their edges and the centre stays on the neck.
                double span = 1 + 0.34 * fold;
                if (shoulder) {
                    double x = lx * wingX, z = lz * wingZ;
                    span += .30 * (x + z) - .15 * Math.abs(x - z);
                }
                double u = rho / span;
                int L = 0, up = 0;
                if (u < 1.05) {
                    double uu = Math.min(1, u);
                    // A steep throat broadens into broken terraces under the deck.
                    double f = (1 - uu) / (1 + 0.65 * uu);
                    // Filaments hang lower beneath the broad folds but leave the central join intact.
                    f += uu * (1 - uu) * Math.clamp(2.4 * fold, -0.28, 1.25);
                    double hv = hash(seed, a + 100, b + 100, 5);
                    L = (int) Math.round(lmax * f + (hv - 0.5) * 1.6);
                    if (u < 0.92) {
                        L = Math.max(1, step * Math.max(1, Math.round(L / (float) step)));
                        if (shoulder) {
                            // Carry the same folded shoulders into the parent deck. A narrow
                            // second cone here left the lowering balanced on a point.
                            double r = u / .92;
                            int terrace = (int) Math.round(3 * (1 - r * r));
                            up = (terrace * umax + 1) / 3;
                        } else if (u < 0.6) {
                            up = (int) Math.round(umax * (1 - u / 0.6)
                                    + (hash(seed, a + 100, b + 100, 9) < 0.3 ? 1 : 0));
                        }
                    } else if (hash(seed, a + 100, b + 100, 17) >= (u - 0.92) / 0.13) {
                        L = step;
                    } else {
                        L = 0;
                    }
                } else if (shelf && u < 1.21 && hash(seed, a + 100, b + 100, 11) < 0.65) {
                    L = -1;
                }
                if (shoulder && L > 0 && (a != 0 || b != 0)
                        && (a == 0 || COLS[a + 20 - Integer.signum(a)][b + 20] <= 0)
                        && (b == 0 || COLS[a + 20][b + 20 - Integer.signum(b)] <= 0)) {
                    L = up = 0;
                }
                // Pull the broad, shallow outer shelf up into its parent. Keep
                // the deep rotating folds and the centre of the throat intact.
                if (shoulder && L > 0) {
                    if (L == step) L = 1;
                    else if (L == 2 * step) L -= step / 2;
                }
                COLS[a + 20][b + 20] = L;
                COLU[a + 20][b + 20] = up;
            }
        }
        // Scale after choosing terraces so the rotating folds keep their identity.
        double anchor = yTop - .55 * drop * neckGrowth;
        // Limit lateral growth over a low ceiling. A deep existing crown
        // already provides some of the overlap under a taller storm.
        double overlap = umax * lh * neckGrowth + growth * (FunnelDeck.joinY(p) - p.baseY - 4);
        rise = Math.max(0, rise - Math.max(0, overlap));
        double slope = shoulder ? .42 / Math.max(drop, .4 * rise) : 0;
        // Keep the deep core locked to the neck. Raise the outer shelf and
        // spread the rest of the climb across the folded crown.
        double shelfLift = .78 * rise;
        double rim = yTop + shelfLift;
        double upperStep = lh * neckGrowth + (rise - shelfLift) / umax;
        q *= growth;
        lh *= neckGrowth;
        for (int a = -half; a <= half; a++) {
            for (int b = -half; b <= half; b++) {
                int L = COLS[a + 20][b + 20];
                if (L == 0) continue;
                boolean scud = L < 0;
                if (scud && COLS[a + 19][b + 20] <= 0 && COLS[a + 21][b + 20] <= 0
                        && COLS[a + 20][b + 19] <= 0 && COLS[a + 20][b + 21] <= 0) continue;
                double lx = a * q, lz = b * q;
                double wx = cx + lx * cr - lz * sr, wz = cz + lx * sr + lz * cr;
                double yb = scud ? (shoulder ? rim : p.baseY) - (0.5 + hash(seed, a, b, 33)) * lh
                        : yTop + underside(L, lmax, lh, shelfLift);
                double yt = scud ? rim : rim + COLU[a + 20][b + 20] * upperStep;
                double h2 = q / 2;
                if (!s.open(FunnelGeometry.WALL)) return;
                double deep = scud ? 0.0 : (double) L / Math.max(1, lmax);
                double fill = FunnelDeck.ambientFill(scud || rise == 0 ? rim - yb : L * lh, drop);
                // Keep hanging folds readable against the already shaded neck.
                double down = CloudPalette.faceFactor(CloudPalette.FACE_DOWN) * (1 - (shoulder ? .16 : .30) * deep);
                int cu = argb(scud ? 0.5 * fade : fade, baseShade(p, down, fill));
                for (int i = 0; i < 4; i++) {
                    wallPoint(s, cx, cz, anchor, slope, wx + (EX[i] * cr - EZ[i] * sr) * h2, yb, wz + (EX[i] * sr + EZ[i] * cr) * h2, cu);
                }
                s.close(FunnelGeometry.WALL);
                if (scud) continue;
                if (p.camY > yt && s.open(FunnelGeometry.WALL)) {
                    int c = argb(fade, baseShade(p, CloudPalette.faceFactor(CloudPalette.FACE_UP), 0));
                    for (int i = 0; i < 4; i++) {
                        wallPoint(s, cx, cz, anchor, slope, wx + (EX[i] * cr - EZ[i] * sr) * h2, yt, wz + (EX[i] * sr + EZ[i] * cr) * h2, c);
                    }
                    s.close(FunnelGeometry.WALL);
                }
                int[] da = {1, 0, -1, 0}, db = {0, 1, 0, -1};
                for (int e = 0; e < 4; e++) {
                    int Ln = Math.max(0, COLS[a + da[e] + 20][b + db[e] + 20]);
                    double ybn = Ln > 0 ? yTop + underside(Ln, lmax, lh, shelfLift) : rim;
                    double ytn = Ln > 0 ? rim + COLU[a + da[e] + 20][b + db[e] + 20] * upperStep : rim;
                    double nlx = da[e], nlz = db[e];
                    double nxx = nlx * cr - nlz * sr, nzz = nlx * sr + nlz * cr;
                    double fx = wx + nxx * h2, fz = wz + nzz * h2;
                    // Cull against the tilted side plane, including views from below.
                    double tilt = slope * (nlx * lx + nlz * lz + h2);
                    if (nxx * (p.camX - fx) + nzz * (p.camZ - fz) <= tilt * (p.camY - anchor)) continue;
                    int i0 = e == 0 ? 1 : e == 1 ? 2 : e == 2 ? 3 : 0, i1 = e == 0 ? 2 : e == 1 ? 3 : e == 2 ? 0 : 1;
                    double p0x = wx + (EX[i0] * cr - EZ[i0] * sr) * h2, p0z = wz + (EX[i0] * sr + EZ[i0] * cr) * h2;
                    double p1x = wx + (EX[i1] * cr - EZ[i1] * sr) * h2, p1z = wz + (EX[i1] * sr + EZ[i1] * cr) * h2;
                    double nl = nxx * p.lt[10] + nzz * p.lt[12];
                    double kSide = CloudPalette.faceFactor(CloudPalette.FACE_NORTH) + 0.1 * Math.round(Math.max(0, Math.min(1, nl + 0.3)) * 3) / 3.0;
                    // the strip under the neighbour's underside and the strip above its top
                    for (int strip = 0; strip < 2; strip++) {
                        double y0 = strip == 0 ? yb : Math.max(ytn, yb), y1 = strip == 0 ? Math.min(ybn, yt) : yt;
                        if (y1 <= y0 + 1e-6) continue;
                        if (!s.open(FunnelGeometry.WALL)) return;
                        double k = strip == 0 ? kSide * 0.9 : kSide;
                        int upper = argb(fade, baseShade(p, k, FunnelDeck.ambientFill(yTop - y1, drop)));
                        // Both ends of an upper strip are inside the deck.
                        int lower = strip == 0 ? argb(fade, baseShade(p, k, fill)) : upper;
                        wallPoint(s, cx, cz, anchor, slope, p0x, y0, p0z, lower);
                        wallPoint(s, cx, cz, anchor, slope, p1x, y0, p1z, lower);
                        wallPoint(s, cx, cz, anchor, slope, p1x, y1, p1z, upper);
                        wallPoint(s, cx, cz, anchor, slope, p0x, y1, p0z, upper);
                        s.close(FunnelGeometry.WALL);
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------- the foot

    private static int soil(FunnelGeometry.Params p, double albedo, double rim) {
        // soil colour from the world, pulled a quarter toward the shared dust; shaded by the palette's ambient and key
        double[] lt = p.lt;
        int out = 0;
        for (int sh = 16, c = 0; sh >= 0; sh -= 8, c++) {
            double base = ((p.groundRgb >> sh & 255) * 0.75 + (FunnelGeometry.DUST >> sh & 255) * 0.25) / 255.0;
            double v = base * albedo * (0.55 * lt[3 + c] + 0.35 * lt[c]) + 0.04 * lt[9] * rim;
            double fog = c == 0 ? fogR : c == 1 ? fogG : fogB;
            v = (v + (fog - v) * hazeW) * Math.min(1, gf) + 0.5 * gadd;
            out = out << 8 | (Math.max(0, Math.min(255, (int) Math.round(v * 255))) & ~3);
        }
        return out;
    }

    // Approximate the shorter path through airborne dust at grazing angles.
    // Shade each corner once so neighbouring faces share colour and coverage.
    private static void dustCorners(FunnelGeometry.Params p, int n, int seg, int ring, double r,
                                    double alpha, double theta, double travel) {
        double dx = p.camX - p.cx, dz = p.camZ - p.cz;
        double pad = 2 * r * r + 1;
        double inv = 1 / (dx * dx + dz * dz + pad);
        for (int j = 0; j < n; j++) {
            double a = TAU * j / n;
            double dot = dx * COS[j] + dz * SIN[j];
            double path = (dot * dot + pad) * inv;
            double density = alpha * path * (1.6 - .6 * path);
            for (int k = 0; k < seg; k++) {
                double h = (double) k / seg;
                // Only texture coordinates wrap. The eddy rises continuously.
                double swirl = vn(seed + ring, (a + theta * .45) * 4 / TAU, h - travel, 4);
                double cover = density * (.68 + .32 * swirl) * (1 - h);
                VCOLOR[k][j] = argb(cover, soil(p, 1 + .3 * swirl, 0));
            }
            VCOLOR[seg][j] = VCOLOR[seg - 1][j] & 0xffffff;
        }
        for (int k = 0; k <= seg; k++) VCOLOR[k][n] = VCOLOR[k][0];
    }

    /** Two bulging dust rings from the ground to the foot height. */
    private static void foot(FunnelGeometry.Params p, FunnelGeometry.Scene s, double h, double fade, int tier) {
        if (p.kind == FunnelGeometry.KIND_WATERSPOUT || p.reach < 0.3) return;
        double wf = p.windFactor;
        if (wf < 0.25) return;
        double hd = footHeight(p, h);
        int n = tier == 0 ? 20 : tier == 1 ? 12 : tier == 2 ? 8 : 6;
        int seg = tier == 0 ? 3 : 2;
        for (int j = 0; j <= n; j++) {
            double a = TAU * (j % n) / n;
            COS[j] = Math.cos(a);
            SIN[j] = Math.sin(a);
        }
        for (int ring = 0; ring < 2; ring++) {
            int layer = ring == 0 ? FunnelGeometry.DEBRIS : FunnelGeometry.SKIRT;
            double r0 = (ring == 0 ? .60 : 1.14) * Math.min(p.rc, 1.2 * rcv(p)) * wf;
            double alpha = (ring == 0 ? .57 : .32) * fade;
            double theta = sense * (ring == 0 ? 0.5 : 0.35) * p.spin;
            int tiles = Math.max(2, (int) Math.round(TAU * r0 / 48.0));
            double travel = (ring == 0 ? .35 : .25) * p.time;
            double rise = frac(travel);
            dustCorners(p, n, seg, ring, r0, alpha, theta, travel);
            centre(p, 0.0, 0);
            double gx = RX[0], gz = RZ[0];
            for (int k = 0; k < seg; k++) {
                double h0 = (double) k / seg, h1 = (double) (k + 1) / seg;
                double ra = r0 * (1 + 0.25 * Math.sin(Math.PI * h0)), rb = r0 * (1 + 0.25 * Math.sin(Math.PI * h1));
                for (int j = 0; j < n; j++) {

                    double a0 = TAU * j / n, a1 = TAU * (j + 1) / n;
                    double am = 0.5 * (a0 + a1);
                    double qx = gx + r0 * Math.cos(am) - p.camX, qz = gz + r0 * Math.sin(am) - p.camZ;
                    if (qx * qx + qz * qz < 144) continue;
                    if (!s.open(layer)) return;
                    double g0 = FunnelGeometry.groundAt(p, j * 24 / n, 24), g1 = FunnelGeometry.groundAt(p, (j + 1) * 24 / n, 24);
                    double u0 = (double) j * tiles / n + frac(theta / TAU * tiles), u1 = (double) (j + 1) * tiles / n + frac(theta / TAU * tiles);
                    double v0 = -h0 * hd / 48.0 + rise, v1 = -h1 * hd / 48.0 + rise;
                    s.put(layer, gx + ra * COS[j], g0 + h0 * hd, gz + ra * SIN[j], u0, v0, VCOLOR[k][j]);
                    s.put(layer, gx + ra * COS[j + 1], g1 + h0 * hd, gz + ra * SIN[j + 1], u1, v0, VCOLOR[k][j + 1]);
                    s.put(layer, gx + rb * COS[j + 1], g1 + h1 * hd, gz + rb * SIN[j + 1], u1, v1, VCOLOR[k + 1][j + 1]);
                    s.put(layer, gx + rb * COS[j], g0 + h1 * hd, gz + rb * SIN[j], u0, v1, VCOLOR[k + 1][j]);
                    s.close(layer);
                }
            }
        }
    }

    /** Far puffs: unfogged billboards on the dust orbit, so the foot stays busy where real particles are culled. */
    private static void puffs(FunnelGeometry.Params p, FunnelGeometry.Scene s, double h, double fade, int tier) {
        if (p.kind == FunnelGeometry.KIND_WATERSPOUT || p.reach < 0.3 || p.windFactor < 0.25) return;
        int count = new int[] {40, 60, 16, 8}[tier];
        double hd = footHeight(p, h);
        centre(p, 0.0, 0);
        double gx = RX[0], gz = RZ[0];
        double dist = Math.hypot(gx - p.camX, gz - p.camZ);
        double minHalf = Math.max(0, dist * pxr / 2);
        for (int i = 0; i < count; i++) {
            double rr = (.27 + 1.12 * hash(seed, i, 1, 0)) * Math.min(p.rc, 1.2 * rcv(p)) * p.windFactor;
            double om = Math.min(1.5, 0.6 * p.vmax * Math.min(1, rr / Math.max(1, p.rc)) / Math.max(rr, 1) * (rr < p.rc ? 1 : p.rc / rr));
            double th = hash(seed, i, 2, 0) * TAU + sense * om * p.time;
            double life = frac(hash(seed, i, 3, 0) + p.time / (6 + 8 * hash(seed, i, 4, 0)));
            double y = 0.05 * hd + life * hd * (0.8 + 0.5 * hash(seed, i, 5, 0));
            if (life > 0.8 && hash(seed, i, 6, (int) (p.time / 6)) < (life - 0.8) * 5) continue;
            double px = gx + rr * Math.cos(th), pz = gz + rr * Math.sin(th);
            double gy = FunnelGeometry.groundAt(p, (int) (th / TAU * 24 + 24) % 24, 24);
            double size = (3 + 9 * hash(seed, i, 7, 0)) * (0.7 + 0.5 * life) * (tier >= 2 ? 1.6 : 1);
            size = Math.max(size, 2 * minHalf);
            double dx = p.camX - px, dz = p.camZ - pz, dl = Math.hypot(dx, dz);
            if (dl < 14) continue;
            double rx = -dz / dl * size / 2, rz = dx / dl * size / 2;
            if (!s.open(PUFF)) return;
            // Let the puffs enter at the ground and lose definition as they rise.
            double loft = Math.min(1, life * 12) * (1 - life);
            int c = argb(.43 * fade * loft * (1 - life), soil(p, 0.8 + 0.3 * hash(seed, i, 8, 0), 0));
            double yy = gy + y;
            s.put(PUFF, px - rx, yy, pz - rz, 0, 1, c);
            s.put(PUFF, px + rx, yy, pz + rz, 1, 1, c);
            s.put(PUFF, px + rx, yy + size, pz + rz, 1, 0, c);
            s.put(PUFF, px - rx, yy + size, pz - rz, 0, 0, c);
            s.close(PUFF);
        }
    }

    /** The rain wrap of looks A to C, kept for a rain-wrapped funnel (tier 0, in rain only). */
    private static void rain(FunnelGeometry.Params p, FunnelGeometry.Scene s, double h, double fade) {
        double a = FunnelGeometry.rainWrapAlpha(p.rain) * fade;
        if (!(a > 0.08)) return;
        int n = 14, seg = 3;
        double r = 1.7 * p.rc;
        int tiles = Math.max(2, (int) Math.round(TAU * r / 32.0));
        double uOff = frac(sense * p.spin * 0.5 / TAU * tiles);
        double top = 0.8 * h;
        int c = argb(a, shade(p, 0.75, 0, 0.3, 0, 0));
        centre(p, 0.0, 0);
        double gx = RX[0], gz = RZ[0];
        for (int k = 0; k < seg; k++) {
            double y0 = top * k / seg, y1 = top * (k + 1) / seg;
            double v0 = -y0 / 48.0 - frac(1.5 * p.time), v1 = -y1 / 48.0 - frac(1.5 * p.time);
            for (int j = 0; j < n; j++) {
                if (!s.open(FunnelGeometry.RAIN)) return;
                double a0 = TAU * j / n, a1 = TAU * (j + 1) / n;
                double u0 = (double) j * tiles / n + uOff, u1 = (double) (j + 1) * tiles / n + uOff;
                s.put(FunnelGeometry.RAIN, gx + r * Math.cos(a0), p.groundY + y0, gz + r * Math.sin(a0), u0, v0, c);
                s.put(FunnelGeometry.RAIN, gx + r * Math.cos(a1), p.groundY + y0, gz + r * Math.sin(a1), u1, v0, c);
                s.put(FunnelGeometry.RAIN, gx + r * Math.cos(a1), p.groundY + y1, gz + r * Math.sin(a1), u1, v1, c);
                s.put(FunnelGeometry.RAIN, gx + r * Math.cos(a0), p.groundY + y1, gz + r * Math.sin(a0), u0, v1, c);
                s.close(FunnelGeometry.RAIN);
            }
        }
    }
}
