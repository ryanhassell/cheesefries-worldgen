package org.realisticworldgen.client.clouds.style.c;

import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import java.util.ArrayList;
import java.util.List;

/**
 * CR17: the style C reference's own scenes ({@code SoftCloudScenes} on branch {@code clouds/style-c}) packed into the
 * textures {@code rwg_cloud_march.fsh} reads, with the reference's camera and light. This is what the CR17 criterion
 * compares: the mirror fed this scene against the reference's cloud-only picture of the same scene.
 *
 * <p>Why the reference's scene and not the shared fixture: the reference places its cumulus on its own 230-block grid
 * with its own per-cloud seeds and a hero cloud, and builds its deck and storms with its own seeds, so the pictures can
 * only agree when the mirror is fed that cloud set. The game feeds the same shader the shared
 * {@link org.realisticworldgen.client.clouds.CumulusField} placement through {@link SoftMarchScene}; only the inputs
 * differ, not the code.
 *
 * <p>Packing: the cumulus grid is a {@link SoftCloudRecords} grid at the reference's origin (−26,000), cell (230) and
 * side (227); each cloud goes into its own grid cell and the hero into its cell, which the reference always leaves empty
 * (a grid cloud that close to the hero is suppressed). The deck is the mid slab of the layer map, packed at 256 blocks
 * per texel so the 256-texel window covers the 30,000-block march. Storms go into slots 0 and up of the bubble and storm
 * textures ({@link SoftStormPack}).
 *
 * <p>Pure: {@code java.*} and the planet's {@link CloudGeometry} only.
 */
public final class SoftMarchParityScene {
    /** The reference's scene seed. */
    public static final long SEED = 20261012L;
    /** The reference's cumulus grid: half extent, spacing and the resulting cells per side. */
    public static final double HALF_EXTENT = 26000;
    public static final double SPACING = 230;
    public static final int CELLS = (int) Math.ceil(2 * HALF_EXTENT / SPACING);
    /** Layer-map scale of the parity scenes: 256 texels of 256 blocks reach past the 30,000-block march. */
    public static final double LAYER_BLOCKS_PER_TEXEL = 256;
    /** The reference camera's vertical field of view (tangent of 35 degrees). */
    public static final double VERTICAL_FOV_DEG = 70;
    /** The scene keys: the six shared scenes and the reference's extra apparent-height view of S4. */
    public static final List<String> KEYS = List.of("s1", "s2", "s3", "s4", "s5", "s6", "s4-apparent");

    private SoftMarchParityScene() {}

    /** One built scene: the packed fields, the frame and the camera, and what the packing could not place. */
    public static final class Built {
        public final String key;
        public final SoftMarchReference.Fields fields;
        public final SoftMarchReference.Frame frame;
        public final SoftMarchReference.Camera camera;
        /** Cumulus the grid could not hold (a hero cell already taken); 0 for every reference scene. */
        public final int cloudsDropped;
        /** Storm values replaced and bubbles beyond the bubble texture's capacity. */
        public final int stormReplaced;
        /** Cumulus clouds packed. */
        public final int clouds;
        /** The camera's facing (horizontal unit vector) and pitch in degrees. */
        public final double yawX, yawZ, pitchDeg;

        Built(String key, SoftMarchReference.Fields fields, SoftMarchReference.Frame frame,
              SoftMarchReference.Camera camera, int clouds, int cloudsDropped, int stormReplaced, double yawX,
              double yawZ, double pitchDeg) {
            this.key = key;
            this.fields = fields;
            this.frame = frame;
            this.camera = camera;
            this.clouds = clouds;
            this.cloudsDropped = cloudsDropped;
            this.stormReplaced = stormReplaced;
            this.yawX = yawX;
            this.yawZ = yawZ;
            this.pitchDeg = pitchDeg;
        }

        /** The mirror of this scene at a picture size. */
        public SoftMarchReference mirror(int width, int height) {
            SoftMarchReference.Camera c = new SoftMarchReference.Camera();
            c.x = camera.x;
            c.y = camera.y;
            c.z = camera.z;
            c.originX = camera.originX;
            c.originZ = camera.originZ;
            c.blocksPerTexel = camera.blocksPerTexel;
            System.arraycopy(SoftMarchScene.invViewProj(yawX, yawZ, pitchDeg, width, height), 0, c.invViewProj, 0, 16);
            return new SoftMarchReference(fields, frame, c, width, height);
        }
    }

    /** The scene's inputs as the reference lists them. */
    private static final class Spec {
        String key;
        int time;
        double camX, camY, camZ, yawX, yawZ, pitch, rainLevel, hazeBeta = 1.0 / 15000, groundY = 63;
        long fieldSeed;
        final List<Layer> layers = new ArrayList<>();
        final List<double[]> decks = new ArrayList<>();
        final List<SoftStormPack.Storm> storms = new ArrayList<>();
    }

    private record Layer(double base, double top, double cover, long seed, double[][] hero) {}

    /** Builds one of {@link #KEYS}. An unknown key gives S1. */
    public static Built build(String key) {
        Spec s = spec(key);
        // The field's own vertical bookkeeping (the reference's addCumulus, addDeck and addStorm).
        double yMin = Double.POSITIVE_INFINITY;
        double yMax = Double.NEGATIVE_INFINITY;
        double rainYMin = Double.POSITIVE_INFINITY;
        double groundShade = 0;
        for (Layer l : s.layers) {
            groundShade = Math.max(groundShade, l.cover);
            yMin = Math.min(yMin, l.base - 1);
            yMax = Math.max(yMax, l.top + 4);
        }
        for (double[] d : s.decks) {
            groundShade = 1;
            yMin = Math.min(yMin, d[0] - 40);
            yMax = Math.max(yMax, d[1] + 12);
            if (d[3] > 0) {
                rainYMin = Math.min(rainYMin, s.groundY);
            }
        }
        for (SoftStormPack.Storm st : s.storms) {
            yMin = Math.min(yMin, st.baseY - 4);
            yMax = Math.max(yMax, st.baseY + (st.topY - st.baseY) * st.exag + 6);
            rainYMin = Math.min(rainYMin, s.groundY);
        }

        SoftCloudRecords.Grid grid = SoftCloudRecords.newGrid(-HALF_EXTENT, -HALF_EXTENT, SPACING, CELLS);
        int clouds = 0;
        int dropped = 0;
        for (Layer l : s.layers) {
            int[] counts = packLayer(l, grid);
            clouds += counts[0];
            dropped += counts[1];
        }

        short[] layers = SoftFieldPack.newLayerMap();
        double originX = s.camX - SoftFieldPack.HALF_TEXELS / 2.0 * LAYER_BLOCKS_PER_TEXEL;
        double originZ = s.camZ - SoftFieldPack.HALF_TEXELS / 2.0 * LAYER_BLOCKS_PER_TEXEL;
        long deckSeed = 0;
        for (double[] d : s.decks) {
            fillSlab(layers, SoftFieldPack.HALF_MID, d[0], d[1], 1, SoftFieldPack.TYPE_DECK);
            deckSeed = (long) d[2];
        }
        for (Layer l : s.layers) {
            fillSlab(layers, SoftFieldPack.HALF_LOW, l.base, l.top, l.cover, SoftFieldPack.TYPE_CUMULUS);
        }

        float[] bubbles = SoftFieldPack.newBubbleTexture();
        float[] storms = SoftStormPack.newStormTexture();
        int stormReplaced = 0;
        for (int i = 0; i < s.storms.size() && i < SoftFieldPack.BUBBLE_SLOTS; i++) {
            stormReplaced += SoftStormPack.pack(s.storms.get(i), i, bubbles, storms);
        }

        SoftMarchReference.Fields fields = new SoftMarchReference.Fields(layers, grid, bubbles, storms, null);
        SoftMarchReference.Frame fr = frame(s.time, s.rainLevel);
        fr.hazeInvLength = s.hazeBeta;
        fr.hazeHeight = 160;
        fr.hazeCameraY = s.camY;
        fr.hazeGroundY = 63;
        fr.hazeQuantum = 0;
        fr.whiteout = 0;
        fr.bands = 9;
        fr.stepCap = 4000;
        fr.fieldYMin = yMin;
        fr.fieldYMax = yMax;
        fr.slabLowest = Math.min(yMin, rainYMin);
        fr.groundShade = groundShade;
        fr.deckSeedMid = deckSeed;
        fr.deckSeedLow = 0;

        SoftMarchReference.Camera cam = new SoftMarchReference.Camera();
        cam.x = s.camX;
        cam.y = s.camY;
        cam.z = s.camZ;
        cam.originX = originX;
        cam.originZ = originZ;
        cam.blocksPerTexel = LAYER_BLOCKS_PER_TEXEL;
        return new Built(s.key, fields, fr, cam, clouds, dropped, stormReplaced, s.yawX, s.yawZ, s.pitch);
    }

    /** The reference's {@code CumulusLayer}: a jittered, clustered grid at the layer's cover, plus the hero clouds. */
    static int[] packLayer(Layer l, SoftCloudRecords.Grid grid) {
        double origin = -HALF_EXTENT;
        double maxDepth = Math.min(60, l.top - l.base);
        double meanArea = 0;
        int samples = 64;
        for (int i = 0; i < samples; i++) {
            double r = radius((i + 0.5) / samples);
            meanArea += 0.95 * Math.PI * r * r / samples;
        }
        double p = Math.min(1, l.cover * SPACING * SPACING / meanArea);
        int clouds = 0;
        int dropped = 0;
        for (int iz = 0; iz < CELLS; iz++) {
            for (int ix = 0; ix < CELLS; ix++) {
                long h = SoftNoise64.mix(l.seed, ix * 73856093L, iz * 19349663L);
                double cx = origin + (ix + 0.12 + 0.76 * SoftNoise64.unit(h, 1, 0)) * SPACING;
                double cz = origin + (iz + 0.12 + 0.76 * SoftNoise64.unit(h, 2, 0)) * SPACING;
                double cluster = 0.2 + 1.6 * SoftNoise64.fbm2(l.seed ^ 0xC1C1L, cx / 2600, cz / 2600, 3);
                if (SoftNoise64.unit(h, 0, 0) >= p * Math.max(0, cluster)) {
                    continue;
                }
                boolean nearHero = false;
                if (l.hero != null) {
                    for (double[] he : l.hero) {
                        if (Math.hypot(cx - he[0], cz - he[1]) < he[2] * 1.3 + SPACING * 0.75) {
                            nearHero = true;
                        }
                    }
                }
                if (nearHero) {
                    continue;
                }
                double u = SoftNoise64.unit(h, 3, 0);
                double r = radius(u);
                double depth = 20 + (maxDepth - 20) * Math.pow(Math.min(1, (r - 30) / 62.0), 0.8)
                        * (0.75 + 0.25 * SoftNoise64.unit(h, 4, 0));
                if (SoftCloudRecords.write(grid, ix, iz, cx, cz, r, Math.max(20, Math.min(maxDepth, depth)), l.base,
                        l.top, h)) {
                    clouds++;
                } else {
                    dropped++;
                }
            }
        }
        if (l.hero != null) {
            for (double[] he : l.hero) {
                int ix = grid.cellOf(grid.originX, he[0]);
                int iz = grid.cellOf(grid.originZ, he[1]);
                if (ix < 0 || iz < 0 || grid.occupied(ix, iz)
                        || !SoftCloudRecords.write(grid, ix, iz, he[0], he[1], he[2], he[3], l.base, l.top, 0x5EEDL)) {
                    dropped++;
                } else {
                    clouds++;
                }
            }
        }
        return new int[]{clouds, dropped};
    }

    static double radius(double u) {
        return 30 + 62 * Math.pow(u, 1.6);
    }

    private static void fillSlab(short[] layers, int half, double base, double top, double cover, int type) {
        for (int tz = 0; tz < SoftFieldPack.LAYER_HEIGHT; tz++) {
            for (int tx = 0; tx < SoftFieldPack.HALF_TEXELS; tx++) {
                int at = SoftFieldPack.layerChannel(half, tx, tz, 0);
                layers[at] = Float.floatToFloat16((float) base);
                layers[at + 1] = Float.floatToFloat16((float) top);
                layers[at + 2] = Float.floatToFloat16((float) cover);
                layers[at + 3] = Float.floatToFloat16((float) type);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------- scenes ---

    private static Spec spec(String key) {
        Spec s = new Spec();
        s.camY = 64.62;
        switch (key) {
            case "s2" -> {
                s1(s);
                s.time = 11600;
            }
            case "s3" -> {
                s.time = 6000;
                s.yawX = -1;
                s.pitch = 0;
                s.rainLevel = 0.75;
                s.hazeBeta = 1.0 / 1500;
                double lcl = CloudGeometry.lclBlocks(12, 0.475);
                double lclEff = CloudGeometry.lclEffective(lcl, 0.3 * CloudGeometry.P0);
                CloudGeometry.Layers out = new CloudGeometry.Layers();
                CloudGeometry.layersTrueScale(63, lcl, lclEff, 1.2, 0, -1, 1, 0, 1, 0, 0.3 * CloudGeometry.P0, 12, 0, 0.475, 63,
                        false, out);
                s.fieldSeed = SEED + 3;
                s.decks.add(new double[]{out.midBaseY, out.midTopY, SEED + 3, 1.0});
            }
            case "s4", "s4-apparent" -> {
                s.time = 9000;
                s.yawX = 1;
                s.pitch = 3;
                s.fieldSeed = SEED + 4;
                s.layers.add(fairCumulus(63, 0.10, null, SEED + 4));
                double el = CloudGeometry.equilibriumLevel(8, 25);
                CloudGeometry.CellHeights h = new CloudGeometry.CellHeights();
                CloudGeometry.cellColumnTrueScale(63, 60, el, CloudGeometry.STAGE_MATURE, 0.45, 22, h);
                SoftStormPack.Storm o = reference(15000, -1500, 1400, h.baseY, h.topY, h.anvilBaseY,
                        h.anvilTopY, 1.5 * (22 - 15), h.anvilSpread, -0.5, -0.866, -1, 0, 0.7, 1);
                if (key.equals("s4-apparent")) {
                    // As the reference's s4apparent: the same cell rebuilt from its own fields, then drawn taller.
                    o = reference(o.cx, o.cz, o.r, o.baseY, o.topY, o.anvilBase, o.anvilTop, o.overshoot,
                            o.reach / o.r, o.ax, o.az, o.mx, o.mz, o.phi,
                            apparentHeight(Math.hypot(o.cx - s.camX, o.cz - s.camZ)));
                }
                s.storms.add(o);
            }
            case "s5" -> {
                s.time = 5000;
                s.camY = 651.62;
                s.yawX = -1;
                s.pitch = -15;
                s.groundY = 70;
                s.fieldSeed = SEED + 5;
                s.layers.add(fairCumulus(70, 0.40, null, SEED + 5));
                double el = CloudGeometry.equilibriumLevel(8, 25);
                double w = 25;
                double base = 200 + 70;
                double elY = 200 + el + 1.5 * Math.max(0, w - 15);
                double anvilBase = Math.max(elY - 20 - 0.6 * w, base);
                double spread = 2.5 * smooth((0.4 - 0.2) / 0.4);
                s.storms.add(reference(-1600, -1400, 1000, base, elY, anvilBase, elY, 1.5 * (w - 15), spread,
                        0, 1, 1, 0.2, 2.1, 1));
            }
            case "s6" -> {
                s.time = 15000;
                s.yawX = 1;
                s.pitch = 20;
                s.fieldSeed = SEED + 6;
                s.layers.add(fairCumulus(63, 0.25, null, SEED + 6));
            }
            default -> s1(s);
        }
        s.key = KEYS.contains(key) ? key : "s1";
        return s;
    }

    private static void s1(Spec s) {
        s.time = 6000;
        s.yawX = -1;
        s.pitch = 20;
        s.fieldSeed = SEED;
        s.layers.add(fairCumulus(63, 0.35, new double[][]{{-1000, 0, 70, 55}}, SEED));
    }

    /** The reference's {@code fairCumulus}: the layer from {@link CloudGeometry} with the scenes' fair-weather inputs. */
    private static Layer fairCumulus(double hMean, double cover, double[][] hero, long seed) {
        CloudGeometry.Layers out = new CloudGeometry.Layers();
        double lcl = CloudGeometry.lclBlocks(26, 0.56);
        CloudGeometry.layersTrueScale(hMean, lcl, lcl, 0.4, 0, 1, 0, cover, 0, 0, 0, 22, 0, 0.56, hMean, false, out);
        return new Layer(out.cumulusBaseY, out.cumulusTopY, cover, seed, hero);
    }

    /** The reference's apparent-height rule for distant cells: {@code 1 + 5 smoothstep(1.5 km, 15 km, d)}. */
    static double apparentHeight(double d) {
        double t = Math.max(0, Math.min(1, (d - 1500) / 13500));
        return 1 + 5 * t * t * (3 - 2 * t);
    }

    static double smooth(double x) {
        double t = Math.max(0, Math.min(1, x));
        return t * t * t * (t * (t * 6 - 15) + 10);
    }

    // ------------------------------------------------------------------------------------------------ light ---

    /**
     * A storm as the reference builds it: the bubble seed is the reference's position hash and the flank towers keep its
     * own constants, so the parity pictures match exactly. The game never uses this: it passes a stable storm id.
     */
    static SoftStormPack.Storm reference(double cx, double cz, double r, double baseY, double topY, double anvilBase,
                                         double anvilTop, double overshoot, double spread, double ax, double az,
                                         double mx, double mz, double phi, double apparent) {
        return SoftStormPack.build(SoftStormPack.referenceSeed(cx, cz), SoftStormPack.referenceFlankSeeds(), cx, cz, r,
                baseY, topY, anvilBase, anvilTop, overshoot, spread, ax, az, mx, mz, phi, apparent);
    }

    /**
     * The reference's {@code setupLight} for a day tick and rain level: the key light (sun above −1 degree, else the
     * moon), its colour through the air mass, vanilla's sky and fog colours scaled by the day, the night floor, vanilla's
     * rain darkening and the sunrise and sunset glow.
     */
    public static SoftMarchReference.Frame frame(int time, double rainLevel) {
        SoftMarchReference.Frame fr = new SoftMarchReference.Frame();
        double sunElev = 90 - Math.abs(time - 6000) * 360.0 / 24000;
        double e = Math.toRadians(sunElev);
        double east = time <= 6000 ? 1 : -1;
        double sunX = east * Math.cos(e);
        double sunY = Math.sin(e);
        double sunZ = 0;
        double dayBrightness = clamp(Math.sin(e) * 2 + 0.5, 0, 1);
        fr.lightIsSun = sunElev > -1;
        if (fr.lightIsSun) {
            fr.lightX = sunX;
            fr.lightY = sunY;
            fr.lightZ = sunZ;
            double el = Math.max(0.5, sunElev);
            double m = 1 / (Math.sin(Math.toRadians(el)) + 0.50572 * Math.pow(el + 6.07995, -1.6364));
            double[] beta = {0.016, 0.045, 0.11};
            for (int i = 0; i < 3; i++) {
                fr.lightColour[i] = Math.exp(-(m - 1) * beta[i]) * 1.15 * smoothstep(-1, 3, sunElev);
            }
        } else {
            fr.lightX = -sunX;
            fr.lightY = -sunY;
            fr.lightZ = -sunZ;
            fr.lightColour[0] = 0.058;
            fr.lightColour[1] = 0.070;
            fr.lightColour[2] = 0.105;
        }
        double b = dayBrightness;
        double[] zen = lin(0x78A7FF);
        double[] fog = lin(0xC0D8FF);
        for (int i = 0; i < 3; i++) {
            fr.skyZenith[i] = zen[i] * b * b;
        }
        fr.skyHorizon[0] = fog[0] * sq(b * 0.94 + 0.06);
        fr.skyHorizon[1] = fog[1] * sq(b * 0.94 + 0.06);
        fr.skyHorizon[2] = fog[2] * sq(b * 0.91 + 0.09);
        double[] nz = lin(0x070D1E);
        double[] nh = lin(0x16203A);
        for (int i = 0; i < 3; i++) {
            fr.skyZenith[i] = Math.max(fr.skyZenith[i], nz[i]);
            fr.skyHorizon[i] = Math.max(fr.skyHorizon[i], nh[i]);
        }
        if (rainLevel > 0) {
            for (double[] c : new double[][]{fr.skyZenith, fr.skyHorizon}) {
                double lum = 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
                for (int i = 0; i < 3; i++) {
                    c[i] = c[i] * (1 - 0.75 * rainLevel) + lum * 0.6 * 0.75 * rainLevel;
                }
            }
        }
        double cs = Math.sin(e);
        if (Math.abs(cs) < 0.4) {
            double fs = cs / 0.4 * 0.5 + 0.5;
            double a = 1 - (1 - Math.sin(fs * Math.PI)) * 0.99;
            fr.glowAlpha = a * a;
            fr.glowColour[0] = srgbToLin(fs * 0.3 + 0.7);
            fr.glowColour[1] = srgbToLin(fs * fs * 0.7 + 0.2);
            fr.glowColour[2] = srgbToLin(0.2);
        }
        return fr;
    }

    static double[] lin(int rgb) {
        return new double[]{srgbToLin(((rgb >> 16) & 255) / 255.0), srgbToLin(((rgb >> 8) & 255) / 255.0),
                srgbToLin((rgb & 255) / 255.0)};
    }

    static double srgbToLin(double c) {
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    static double clamp(double x, double a, double b) {
        return x < a ? a : (x > b ? b : x);
    }

    static double sq(double x) {
        return x * x;
    }

    static double smoothstep(double a, double b, double x) {
        double t = clamp((x - a) / (b - a), 0, 1);
        return t * t * (3 - 2 * t);
    }
}
