package org.realisticworldgen.client.clouds.gpu;

import org.realisticworldgen.client.clouds.CloudPalette;
import org.realisticworldgen.client.clouds.FaceLightTerms;
import org.realisticworldgen.client.clouds.FarPlane;
import org.realisticworldgen.client.clouds.HazeModel;
import org.realisticworldgen.client.clouds.PackedFace;
import org.realisticworldgen.client.clouds.style.b.PuffyLight;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Every per-frame scalar the cloud shaders read through the {@code CloudFrame} block (CLOUD-RENDERER.md 2.1,
 * {@code cloud_frame.glsl}): six vec4 in this order.
 *
 * <pre>
 * LightDirFlash   xyz unit vector toward the key light (sun, or moon at night); w lightning flash 0..1
 * LightColorRim   rgb key-light colour (linear, CloudPalette); a rim (silver-lining) gain
 * HazeColorWhite  rgb this frame's final fog colour; a whiteout weight 0..1
 * HazeParams      x 1 / L (blocks); y haze scale height H; z camera Y; w ground Y reference
 * FarParams       x compression start a; y compression limit b; z depthFar; w 1 / haze steps
 * TimeStyle       x seconds (wrapped); y style id (0 A, 1 B, 2 C); z light bands; w the distance fade end in blocks (CloudDistanceFade; 0: no fade)
 * AmbientTop      rgb ambient colour of an up face (CM-6: the face's ambient byte scales it); a unused
 * AmbientSide     rgb ambient colour of a side face; a unused
 * AmbientBottom   rgb ambient colour of a down face; a unused
 * BounceColor     rgb underside bounce colour (style A; 0 for B); a unused
 * </pre>
 *
 * <p>CM-6: the face colour bits carry only light-independent coefficients ({@link FaceLightTerms}); the vertex shader
 * multiplies them by these colours every frame. In a style B frame (id 1) the key and the three ambient colours are B's
 * palette ({@link PuffyLight#palette}) for every face, near voxels and far A-mesher tiles alike.
 *
 * <p>{@link #of} builds the values from plain inputs with the shared pure models ({@link CloudPalette},
 * {@link HazeModel}, {@link FarPlane}), so the frame block is the same numbers the CPU previews use. Pure: no Minecraft
 * imports. Every input is clamped and counted ({@link #clampedInputs()}), never thrown on.
 */
public final class CloudFrameValues {
    /** Seconds are wrapped to this period so a float keeps millisecond precision in a long session. */
    public static final double SECONDS_PERIOD = 3_600.0;
    /** Light bands are kept in [1, 64]: the shaders divide by them. */
    public static final int MIN_BANDS = 1;
    public static final int MAX_BANDS = 64;
    /** The sun is the key light down to this elevation (the middle of CloudPalette's twilight band); the moon below. */
    public static final double MOON_BELOW_DEG = -2.0;

    private static final AtomicLong CLAMPED = new AtomicLong();

    public float lightX, lightY = 1, lightZ, flash;
    public float lightR = 1, lightG = 1, lightB = 1, rimGain;
    public float hazeR = .75f, hazeG = .85f, hazeB = 1, whiteout;
    public float inverseVisibility = (float) (1 / HazeModel.CLEAR_LENGTH_BLOCKS);
    public float hazeScaleHeight = (float) HazeModel.CLEAR_HEIGHT_BLOCKS, cameraY, groundY = (float) HazeModel.SEA_LEVEL_Y;
    public float farStart, farLimit, depthFar, hazeStep = 1f / HazeModel.SNAP_STEPS;
    public float seconds, styleId, bands = 8, fadeEnd;
    /** CM-6: ambient colours by face class and the bounce colour (rgb each), see the class comment. */
    public float topR = .6f, topG = .6f, topB = .6f, sideR = .6f, sideG = .6f, sideB = .6f;
    public float bottomR = .6f, bottomG = .6f, bottomB = .6f, bounceR, bounceG, bounceB;

    /** The plain inputs of one frame. Fog colour is 0xRRGGBB; style id 0 A, 1 B, 2 C. */
    public record Inputs(double dayTimeTicks, double rain, double flash, int fogRgb, double environmentalFogEnd,
                         double cameraY, double groundY, double depthFar, double seconds, int styleId, int bands,
                         double overcast) {
        /** The inputs with no overcast (0): the light the frame had before WX-9. */
        public Inputs(double dayTimeTicks, double rain, double flash, int fogRgb, double environmentalFogEnd,
                      double cameraY, double groundY, double depthFar, double seconds, int styleId, int bands) {
            this(dayTimeTicks, rain, flash, fogRgb, environmentalFogEnd, cameraY, groundY, depthFar, seconds, styleId, bands, 0);
        }
    }

    /** Builds a frame from its inputs. */
    public static CloudFrameValues of(Inputs in) {
        return of(in, 0);
    }

    public static CloudFrameValues of(Inputs in, double underDeck) {
        CloudFrameValues v = new CloudFrameValues();
        double rain = unit(in.rain());
        double overcast = unit(in.overcast());
        double elevation = CloudPalette.sunElevationDeg(finite(in.dayTimeTicks(), 6000));
        CloudPalette.Light light = CloudPalette.light(elevation, CloudPalette.skyLightFactor(finite(in.dayTimeTicks(), 6000)),
                rain, overcast);
        double[] dir = keyLightDirection(finite(in.dayTimeTicks(), 6000));
        v.lightX = (float) dir[0];
        v.lightY = (float) dir[1];
        v.lightZ = (float) dir[2];
        v.flash = (float) unit(in.flash());
        v.lightR = (float) clamp(light.keyR(), 0, 2);
        v.lightG = (float) clamp(light.keyG(), 0, 2);
        v.lightB = (float) clamp(light.keyB(), 0, 2);
        v.rimGain = (float) clamp(light.rimStrength(), 0, 2);
        v.styleId = clampInt(in.styleId(), 0, 2);
        if (v.styleId == 1) {
            PuffyLight.Palette p = PuffyLight.palette(elevation, rain, overcast);
            v.lightR = (float) clamp(p.light().r(), 0, 2);
            v.lightG = (float) clamp(p.light().g(), 0, 2);
            v.lightB = (float) clamp(p.light().b(), 0, 2);
            v.setAmbient(p.top().r(), p.top().g(), p.top().b(), p.side().r(), p.side().g(), p.side().b(), p.bottom().r(),
                    p.bottom().g(), p.bottom().b(), 0, 0, 0);
        } else {
            v.setAmbient(light.ambientR(), light.ambientG(), light.ambientB(), light.ambientR(), light.ambientG(),
                    light.ambientB(), light.ambientR(), light.ambientG(), light.ambientB(), light.bounceR(),
                    light.bounceG(), light.bounceB());
        }
        v.hazeR = (in.fogRgb() >> 16 & 255) / 255f;
        v.hazeG = (in.fogRgb() >> 8 & 255) / 255f;
        v.hazeB = (in.fogRgb() & 255) / 255f;
        v.whiteout = (float) HazeModel.whiteout(in.environmentalFogEnd());
        v.inverseVisibility = (float) (1 / HazeModel.lengthBlocks(rain, underDeck));
        v.hazeScaleHeight = (float) HazeModel.heightBlocks(rain);
        v.cameraY = (float) clamp(finite(in.cameraY(), HazeModel.SEA_LEVEL_Y), -1e6, 1e6);
        v.groundY = (float) clamp(finite(in.groundY(), HazeModel.SEA_LEVEL_Y), -1e6, 1e6);
        double far = clamp(finite(in.depthFar(), FarPlane.MIN_DEPTH_FAR), FarPlane.MIN_DEPTH_FAR, FarPlane.MAX_DEPTH_FAR);
        v.depthFar = (float) far;
        v.farStart = (float) FarPlane.start(far);
        v.farLimit = (float) FarPlane.limit(far);
        v.hazeStep = 1f / HazeModel.SNAP_STEPS;
        double s = finite(in.seconds(), 0) % SECONDS_PERIOD;
        v.seconds = (float) (s < 0 ? s + SECONDS_PERIOD : s);
        v.bands = clampInt(in.bands(), MIN_BANDS, MAX_BANDS);
        return v;
    }

    private void setAmbient(double tr, double tg, double tb, double sr, double sg, double sb, double br, double bg,
                            double bb, double nr, double ng, double nb) {
        topR = (float) clamp(tr, 0, 2);
        topG = (float) clamp(tg, 0, 2);
        topB = (float) clamp(tb, 0, 2);
        sideR = (float) clamp(sr, 0, 2);
        sideG = (float) clamp(sg, 0, 2);
        sideB = (float) clamp(sb, 0, 2);
        bottomR = (float) clamp(br, 0, 2);
        bottomG = (float) clamp(bg, 0, 2);
        bottomB = (float) clamp(bb, 0, 2);
        bounceR = (float) clamp(nr, 0, 2);
        bounceG = (float) clamp(ng, 0, 2);
        bounceB = (float) clamp(nb, 0, 2);
    }

    /** The frame's colours for {@link FaceLightTerms#lit}: the CPU mirror of the vertex shader's inputs. */
    public FaceLightTerms.Env env() {
        return new FaceLightTerms.Env(styleId == 1, new double[] {lightR, lightG, lightB},
                new double[] {topR, topG, topB}, new double[] {sideR, sideG, sideB},
                new double[] {bottomR, bottomG, bottomB}, new double[] {bounceR, bounceG, bounceB}, rimGain);
    }

    /**
     * The vertex shader's colour of one packed face (word 1 {@code w1}) whose cell centre is at (cx, cy, cz) relative to the
     * camera, before the flash and the haze: linear per channel, 0..1. The CPU previews and the tests use it.
     */
    public double[] lit(int w1, double cx, double cy, double cz) {
        double len = Math.max(1e-9, Math.sqrt(cx * cx + cy * cy + cz * cz));
        double cos = (cx * lightX + cy * lightY + cz * lightZ) / len;
        return FaceLightTerms.lit(PackedFace.rgb(w1), PackedFace.direction(w1), PackedFace.thin(w1), env(),
                new double[] {lightX, lightY, lightZ}, cos);
    }

    /** {@link #lit} as 0xRRGGBB. */
    public int litRgb(int w1, double cx, double cy, double cz) {
        double[] c = lit(w1, cx, cy, cz);
        return (int) Math.round(c[0] * 255) << 16 | (int) Math.round(c[1] * 255) << 8 | (int) Math.round(c[2] * 255);
    }

    /**
     * The unit vector toward the key light at a day time: the sun on vanilla's east-to-west path (rising at +X at tick
     * 0, overhead at 6000, setting at -X at 12000), or the moon opposite it once the sun is below
     * {@link #MOON_BELOW_DEG}.
     */
    public static double[] keyLightDirection(double dayTimeTicks) {
        double t = finite(dayTimeTicks, 6000) % CloudPalette.DAY_TICKS;
        if (t < 0) {
            t += CloudPalette.DAY_TICKS;
        }
        double angle = t / CloudPalette.DAY_TICKS * 2 * Math.PI;
        double x = Math.cos(angle), y = Math.sin(angle);
        if (CloudPalette.sunElevationDeg(t) < MOON_BELOW_DEG) {
            x = -x;
            y = -y;
        }
        return new double[] {x, y, 0};
    }

    /** The 40 floats in std140 order (ten vec4). */
    public float[] toArray() {
        return new float[] {
            lightX, lightY, lightZ, flash,
            lightR, lightG, lightB, rimGain,
            hazeR, hazeG, hazeB, whiteout,
            inverseVisibility, hazeScaleHeight, cameraY, groundY,
            farStart, farLimit, depthFar, hazeStep,
            seconds, styleId, bands, fadeEnd,
            topR, topG, topB, 0, sideR, sideG, sideB, 0, bottomR, bottomG, bottomB, 0, bounceR, bounceG, bounceB, 0};
    }

    /** Inputs replaced or clamped since the process started. */
    public static long clampedInputs() {
        return CLAMPED.get();
    }

    private static double finite(double value, double fallback) {
        if (Double.isFinite(value)) {
            return value;
        }
        CLAMPED.incrementAndGet();
        return fallback;
    }

    private static double unit(double value) {
        return clamp(finite(value, 0), 0, 1);
    }

    private static double clamp(double value, double lo, double hi) {
        if (value < lo) {
            CLAMPED.incrementAndGet();
            return lo;
        }
        if (value > hi) {
            CLAMPED.incrementAndGet();
            return hi;
        }
        return value;
    }

    private static int clampInt(int value, int lo, int hi) {
        if (value < lo || value > hi) {
            CLAMPED.incrementAndGet();
            return Math.max(lo, Math.min(hi, value));
        }
        return value;
    }
}
