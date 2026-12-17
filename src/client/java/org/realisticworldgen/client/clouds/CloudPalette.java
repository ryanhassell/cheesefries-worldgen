package org.realisticworldgen.client.clouds;

/**
 * Light colours of the cloud renderer, shared by every style (CLOUD-RENDERER sections 1.11 and 4): vanilla's face
 * shading, the key light and sky ambient by sun, sky-light and rain (style A's STYLE.md tables), the low-sun bottom
 * bounce and the forward-scatter rim strength, and the multiply by vanilla's {@code cloudColor}.
 *
 * <p>All light values are linear, with 1 meaning the vanilla full value. The blue ambient at noon is 1.04, so a
 * channel may exceed 1 slightly; {@link #tint} clamps the final 8-bit value. The 8-level quantisation of the faces is
 * the mesher's job, not this class's.
 *
 * <p>Pure Java with no Minecraft imports. Inputs are clamped and never thrown on: a NaN input counts as zero, or as
 * the horizon for the sun.
 */
public final class CloudPalette {
    /** Face directions in Minecraft's {@code Direction} ordinal order. */
    public static final int FACE_DOWN = 0;
    public static final int FACE_UP = 1;
    public static final int FACE_NORTH = 2;
    public static final int FACE_SOUTH = 3;
    public static final int FACE_WEST = 4;
    public static final int FACE_EAST = 5;

    /** Vanilla {@code clouds.vsh} face factors: bottom 0.70, top 1, north and south 0.80, west and east 0.90. */
    private static final double[] FACE_FACTOR = {0.70, 1.00, 0.80, 0.80, 0.90, 0.90};

    /** A day's length in ticks. Times wrap every 24,000 ticks. */
    public static final double DAY_TICKS = 24_000;

    /** The twilight band of the blend between the night and day tables, in degrees of sun elevation. */
    private static final double TWILIGHT_LOW_DEG = -6;
    private static final double TWILIGHT_HIGH_DEG = 2;

    private static final double RAIN_AMBIENT_R = 0.66;
    private static final double RAIN_AMBIENT_G = 0.68;
    private static final double RAIN_AMBIENT_B = 0.73;
    private static final double RAIN_BOUNCE = 0.02;

    /** WX-9: how much of the ambient a fully overcast sky removes (ambient x (1 - 0.55 overcast)). */
    public static final double OVERCAST_AMBIENT_CUT = 0.55;

    private CloudPalette() {}

    /**
     * The light of one frame: the key light (sun by day, moon by night, dimmed under rain), the sky ambient, the
     * bottom bounce and the forward-scatter rim strength (0 under rain).
     */
    public record Light(
            double keyR, double keyG, double keyB,
            double ambientR, double ambientG, double ambientB,
            double bounceR, double bounceG, double bounceB,
            double rimStrength) {}

    /**
     * Vanilla's face factor for a face direction ({@link #FACE_DOWN} to {@link #FACE_EAST}). An unknown direction
     * gives 1 (the top face's factor), so a bad input never throws.
     */
    public static double faceFactor(int face) {
        return face >= 0 && face < FACE_FACTOR.length ? FACE_FACTOR[face] : 1.0;
    }

    /**
     * The sun's elevation in degrees at a day time in ticks (wrapping every 24,000): 90 at noon (6000), 0 at sunrise
     * (0) and sunset (12000), -45 at 15000 and -90 at midnight (18000). The vanilla sun path, with no tilt.
     */
    public static double sunElevationDeg(double timeTicks) {
        if (!Double.isFinite(timeTicks)) {
            return 0;
        }
        double delta = wrap(timeTicks - 6000);
        if (delta >= DAY_TICKS / 2) {
            delta -= DAY_TICKS;
        }
        return 90 - Math.abs(delta) * 360 / DAY_TICKS;
    }

    /**
     * The sky-light factor of the ambient at a day time: 1 until the evening at 11,270 ticks, then down to 0.24 by
     * 13,140 (the dimming of vanilla's sky light at dusk), held at 0.24 until 22,130 and then restored to 1 by the
     * day's wrap at 24,000, so the factor is continuous through midnight and the dawn twilight. Night uses its own
     * ambient and ignores it.
     */
    public static double skyLightFactor(double timeTicks) {
        if (!Double.isFinite(timeTicks)) {
            return 1;
        }
        double t = wrap(timeTicks);
        if (t <= 11_270) {
            return 1;
        }
        if (t < 22_130) {
            return 1 - 0.76 * clamp((t - 11_270) / 1_870, 0, 1);
        }
        return 0.24 + 0.76 * clamp((t - 22_130) / 1_870, 0, 1);
    }

    /**
     * The frame's light for a sun elevation in degrees, a sky-light factor (see {@link #skyLightFactor}) and a local
     * rain fraction. Rain is clamped to [0, 1] and blends linearly with the clear light.
     *
     * <ul>
     *   <li>Sun up (2 degrees and above): the airmass-tinted sun, normalised so red is 1 at high sun and 1.25 at 6
     *       degrees or lower; ambient from (.58, .62, .84) at dusk to (.92, .95, 1.04) at noon, times the sky-light
     *       factor; bounce from (.06, .07, .05) to (.36, .23, .12) at low sun; rim 1.0 to 1.4.</li>
     *   <li>Sun down (-6 degrees and below): the moon (.34, .38, .52), ambient (.075, .085, .135), bounce about 0,
     *       rim 1.8.</li>
     *   <li>Twilight (between -6 and 2 degrees): every value above blends with a smoothstep weight, so the light is
     *       continuous through the horizon.</li>
     *   <li>Rain: key times 0.5, ambient toward (.66, .68, .73), bounce toward .02, rim toward 0.</li>
     * </ul>
     */
    public static Light light(double sunElevationDeg, double skyLightFactor, double rain) {
        return light(sunElevationDeg, skyLightFactor, rain, 0);
    }

    /**
     * {@link #light(double, double, double)} with the WX-9 overcast input (0 clear sky overhead, 1 fully overcast; clamped, NaN
     * is 0): the ambient times {@code 1 - 0.55 overcast} and the rim times {@code 1 - overcast}. The key light and the bounce
     * are unchanged, so sunlit tops stay white; an overcast of 0 gives exactly the three-argument light.
     */
    public static Light light(double sunElevationDeg, double skyLightFactor, double rain, double overcast) {
        double oc = Double.isNaN(overcast) ? 0 : clamp(overcast, 0, 1);
        double elevation = Double.isNaN(sunElevationDeg) ? 0 : clamp(sunElevationDeg, -90, 90);
        double sky = Double.isNaN(skyLightFactor) ? 1 : clamp(skyLightFactor, 0, 1);
        double r = Double.isNaN(rain) ? 0 : clamp(rain, 0, 1);
        // Day and night are both evaluated and blended over the twilight band (see twilightWeight), so the lighting
        // moves smoothly through the horizon instead of popping at dawn and dusk. The day branch is valid at any
        // elevation (its airmass clamps at 0.5 degrees), so noon, 3 and 6 degrees and night read the tables exactly.
        double eff = Math.max(0.5, elevation);
        double airmass = 1 / (Math.sin(Math.toRadians(eff)) + 0.15 * Math.pow(eff + 3.885, -1.253));
        double red = Math.exp(-0.015 * airmass), green = Math.exp(-0.045 * airmass), blue = Math.exp(-0.11 * airmass);
        double strength = 1 + 0.25 * clamp((20 - elevation) / 14, 0, 1);
        double dayKr = strength;
        double dayKg = strength * green / red;
        double dayKb = strength * blue / red;
        double dusk = clamp((elevation - 4) / 20, 0, 1);
        double low = 1 - dusk;
        double dayAr = (0.58 + 0.34 * dusk) * sky;
        double dayAg = (0.62 + 0.33 * dusk) * sky;
        double dayAb = (0.84 + 0.20 * dusk) * sky;
        double dayBr = 0.06 + 0.30 * low;
        double dayBg = 0.07 + 0.16 * low;
        double dayBb = 0.05 + 0.07 * low;
        double dayRim = 1.0 + 0.4 * low;
        double w = twilightWeight(elevation);
        double kr = lerp(0.34, dayKr, w);
        double kg = lerp(0.38, dayKg, w);
        double kb = lerp(0.52, dayKb, w);
        double ar = lerp(0.075, dayAr, w);
        double ag = lerp(0.085, dayAg, w);
        double ab = lerp(0.135, dayAb, w);
        double br = lerp(0.01, dayBr, w);
        double bg = lerp(0.012, dayBg, w);
        double bb = lerp(0.02, dayBb, w);
        double rim = lerp(1.8, dayRim, w);
        double keyScale = 1 - 0.5 * r;
        double ambientScale = 1 - OVERCAST_AMBIENT_CUT * oc;
        return new Light(
                kr * keyScale, kg * keyScale, kb * keyScale,
                lerp(ar, RAIN_AMBIENT_R, r) * ambientScale, lerp(ag, RAIN_AMBIENT_G, r) * ambientScale,
                lerp(ab, RAIN_AMBIENT_B, r) * ambientScale,
                lerp(br, RAIN_BOUNCE, r), lerp(bg, RAIN_BOUNCE, r), lerp(bb, RAIN_BOUNCE, r),
                lerp(rim, 0, r) * (1 - oc));
    }

    /** The sky darkness at which the cloud light counts as fully rained on (the same 0.75 as the sky's rain level). */
    static final double DARKNESS_FOR_FULL_RAIN = 0.75;

    /**
     * WX-9: the rain the cloud light reads from the camera sample's sky darkness: {@code clamp01(skyDarkness / 0.75)}. It has no
     * sun-occlusion floor, so the sky's rain level (and WX-3's lower floor) never reaches the clouds. NaN is 0.
     */
    public static double lightRainFromSkyDarkness(double skyDarkness) {
        return clamp(skyDarkness / DARKNESS_FOR_FULL_RAIN, 0, 1);
    }

    /** WX-9: the overcast the cloud light reads from the camera sample's sky darkness: {@code clamp01(skyDarkness)}. NaN is 0. */
    public static double overcastFromSkyDarkness(double skyDarkness) {
        return clamp(skyDarkness, 0, 1);
    }

    /**
     * The day weight of the twilight blend: 0 at or below -6 degrees (the night table), 1 at or above +2 degrees (the
     * day table), a smoothstep in between. NaN counts as the horizon.
     */
    static double twilightWeight(double sunElevationDeg) {
        double elevation = Double.isNaN(sunElevationDeg) ? 0 : clamp(sunElevationDeg, -90, 90);
        double t = clamp((elevation - TWILIGHT_LOW_DEG) / (TWILIGHT_HIGH_DEG - TWILIGHT_LOW_DEG), 0, 1);
        return t * t * (3 - 2 * t);
    }

    /**
     * Multiplies a linear lit colour by vanilla's {@code cloudColor} (an RGB value; its alpha is ignored) and returns
     * the 8-bit packed {@code 0xRRGGBB}. Each channel is rounded and clamped to [0, 255].
     */
    public static int tint(double red, double green, double blue, int cloudColorRgb) {
        return channel(red, cloudColorRgb >> 16 & 255) << 16
                | channel(green, cloudColorRgb >> 8 & 255) << 8
                | channel(blue, cloudColorRgb & 255);
    }

    private static int channel(double lit, int cloudChannel) {
        return (int) Math.round(clamp(lit * cloudChannel, 0, 255));
    }

    /** Wraps a time into [0, 24,000): {@code timeTicks} modulo one day, never negative. */
    private static double wrap(double timeTicks) {
        double t = timeTicks % DAY_TICKS;
        if (t < 0) {
            t += DAY_TICKS;
        }
        return t;
    }

    private static double lerp(double from, double to, double t) {
        return from + (to - from) * t;
    }

    private static double clamp(double x, double lo, double hi) {
        if (Double.isNaN(x) || x < lo) {
            return lo;
        }
        return x > hi ? hi : x;
    }
}
