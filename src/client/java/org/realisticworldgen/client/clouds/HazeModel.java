package org.realisticworldgen.client.clouds;

/**
 * Aerial haze of clouds toward the frame's fog colour (CLOUD-RENDERER section 1.7). Shared by every cloud style.
 *
 * <p>The aerial term is {@code f = 1 - exp(-d * rhoBar / L)}. {@code rhoBar} is the closed-form mean of
 * {@code exp(-h / H)} along the sight line, where {@code h} is the height above the reference ground {@code yRef}
 * (sea level when unknown). {@code L} and {@code H} blend linearly with local rain. Heights below {@code yRef} count as
 * {@code h = 0}, which is how the style A preview computed the same term.
 *
 * <p>The whiteout of {@link org.realisticworldgen.client.CloudFog} carries over unchanged: an environmental fog end
 * at or under 48 blocks gives weight 1 at every distance, easing to 0 at 96. The weight of a face is the larger of
 * the two terms, snapped to 1/32 steps, so every face has one flat weight and never a gradient.
 *
 * <p>Pure Java: no Minecraft imports, so the focused tests run without the game. Inputs are clamped, never thrown
 * on: a NaN distance or height counts as zero, an infinite one as a finite maximum.
 */
public final class HazeModel {
    /** The reference ground of the planet's sea level, and the default {@code yRef}. */
    public static final double SEA_LEVEL_Y = 63;
    /** Clear-sky length scale L, in blocks. */
    public static final double CLEAR_LENGTH_BLOCKS = 20_000;
    /** Steady-rain length scale L, in blocks. */
    public static final double RAIN_LENGTH_BLOCKS = 2_600;
    /** Clear-sky height scale H, in blocks. */
    public static final double CLEAR_HEIGHT_BLOCKS = 150;
    /** Steady-rain height scale H, in blocks. */
    public static final double RAIN_HEIGHT_BLOCKS = 400;
    /** Environmental fog end at or under which the whiteout is full. */
    public static final double WHITEOUT_END = 48;
    /** Environmental fog end at or over which the whiteout has gone. */
    public static final double WHITEOUT_RAMP_END = 96;
    /** Number of steps the weight is snapped to on [0, 1]. */
    public static final int SNAP_STEPS = 32;
    /** Distances are clamped to this many blocks, so an infinite input stays finite. */
    public static final double MAX_DISTANCE = 1e7;
    /** Heights above the reference are clamped to this many blocks, for the same reason. */
    static final double MAX_HEIGHT = 1e6;

    private HazeModel() {}

    /** The length scale L in blocks at a rain fraction (clamped to [0, 1]): 20,000 clear, 2,600 steady rain. */
    public static double lengthBlocks(double rain) {
        return lerp(CLEAR_LENGTH_BLOCKS, RAIN_LENGTH_BLOCKS, unit(rain));
    }

    public static double lengthBlocks(double rain, double underDeck) {
        return lerp(lengthBlocks(rain), 160, unit(underDeck));
    }

    /** The height scale H in blocks at a rain fraction (clamped to [0, 1]): 150 clear, 400 steady rain. */
    public static double heightBlocks(double rain) {
        return lerp(CLEAR_HEIGHT_BLOCKS, RAIN_HEIGHT_BLOCKS, unit(rain));
    }

    /**
     * The whiteout weight of an environmental fog end: 1 at or under {@value #WHITEOUT_END} blocks, 0 at or over
     * {@value #WHITEOUT_RAMP_END}, smoothstep between. A NaN end means no whiteout, as in {@code CloudFog.mix}.
     */
    public static double whiteout(double environmentalEnd) {
        if (Double.isNaN(environmentalEnd)) {
            return 0;
        }
        double t = clamp((environmentalEnd - WHITEOUT_END) / (WHITEOUT_RAMP_END - WHITEOUT_END), 0, 1);
        return 1 - t * t * (3 - 2 * t);
    }

    /**
     * The aerial haze term in [0, 1], not snapped. {@code distance} is the horizontal length of the sight line in
     * blocks; {@code eyeY} and {@code targetY} are the heights of its ends; {@code yRef} is the ground the density is
     * measured from; {@code rain} is the local rain fraction.
     */
    public static double aerial(double distance, double eyeY, double targetY, double yRef, double rain) {
        double d = Double.isNaN(distance) ? 0 : clamp(distance, 0, MAX_DISTANCE);
        double h0 = heightAbove(eyeY, yRef);
        double h1 = heightAbove(targetY, yRef);
        double height = heightBlocks(rain);
        double density;
        if (Math.abs(h1 - h0) < 1) {
            density = Math.exp(-0.5 * (h0 + h1) / height);
        } else {
            density = height / (h1 - h0) * (Math.exp(-h0 / height) - Math.exp(-h1 / height));
        }
        return clamp(1 - Math.exp(-d * density / lengthBlocks(rain)), 0, 1);
    }

    /**
     * The weight one cloud face or voxel is drawn with toward the fog colour: the larger of the aerial term and the
     * whiteout, snapped to 1/32 steps. In [0, 1]; 0 at zero distance in clear air.
     */
    public static double weight(double distance, double eyeY, double targetY, double yRef, double rain,
            double environmentalEnd) {
        return snap(Math.max(aerial(distance, eyeY, targetY, yRef, rain), whiteout(environmentalEnd)));
    }

    /** Snaps a weight to the nearest 1/32 step after clamping it to [0, 1]. NaN gives 0. */
    public static double snap(double weight) {
        return Math.round(clamp(weight, 0, 1) * SNAP_STEPS) / (double) SNAP_STEPS;
    }

    private static double heightAbove(double y, double yRef) {
        double ref = Double.isNaN(yRef) ? SEA_LEVEL_Y : yRef;
        if (Double.isNaN(y)) {
            return 0;
        }
        return clamp(y - ref, 0, MAX_HEIGHT);
    }

    private static double unit(double rain) {
        return clamp(rain, 0, 1);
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
