package org.realisticworldgen.client.clouds;

import java.util.concurrent.atomic.AtomicLong;

/**
 * The full-eye-distance far plane (CLOUD-RENDERER.md 1.6). Every cloud vertex is compressed radially in view space by
 * its full eye distance, so depth order is kept, directions (and so screen positions) are exact, and nothing reaches the
 * far plane: a distance d maps to {@code d' = d} up to {@code a = 0.75 F}, then {@code a + (b - a)(d - a)/((d - a) + (b - a))}
 * with {@code b = 0.97 F}, which stays below b for every finite d.
 *
 * <p>This is the Java mirror of {@code cloud_far_compress} in {@code assets/shaders/include/cloud_frame.glsl}. Haze and
 * lighting use the uncompressed distance; this class does not touch them.
 *
 * <p>Invalid inputs are clamped and counted, never thrown; see {@link #clampedInputs()}.
 */
public final class FarPlane {
    /** Start of compression, as a fraction of the far plane. */
    public static final double START_FRACTION = 0.75;
    /** Limit of compression, as a fraction of the far plane. Every compressed distance stays below it. */
    public static final double LIMIT_FRACTION = 0.97;
    /** Smallest far plane used for compression; a smaller or invalid value is clamped to it. */
    public static final double MIN_DEPTH_FAR = 1.0;
    /** Largest far plane used for compression: 4,096 chunks of 16 blocks. A larger value is clamped to it. */
    public static final double MAX_DEPTH_FAR = 65_536.0;

    private static final AtomicLong CLAMPED = new AtomicLong();

    private FarPlane() {}

    /**
     * The level's far plane in blocks: {@code depthFar = max(renderDistance * 16 * 4, cloudRange * 16)} (JAR, Camera.update).
     * Default 12 and 128 gives 2,048. Negative inputs are clamped to 0 and counted, and the result is kept in range.
     */
    public static double depthFar(int renderDistanceChunks, int cloudRangeChunks) {
        int rd = clampChunks(renderDistanceChunks);
        int cr = clampChunks(cloudRangeChunks);
        return clampDepth(Math.max(rd * 16.0 * 4.0, cr * 16.0));
    }

    /** Start of compression, {@code a = 0.75 F}, for a valid far plane. */
    public static double start(double depthFar) {
        return START_FRACTION * clampDepth(depthFar);
    }

    /** Limit of compression, {@code b = 0.97 F}, for a valid far plane. */
    public static double limit(double depthFar) {
        return LIMIT_FRACTION * clampDepth(depthFar);
    }

    /**
     * Compressed eye distance {@code d'} for an uncompressed eye distance {@code d} (blocks) and far plane {@code depthFar}.
     * Identity for {@code d <= a}; strictly increasing; below {@code b} for every finite {@code d}; {@code b} for +infinity.
     */
    public static double compress(double d, double depthFar) {
        double far = clampDepth(depthFar);
        double a = START_FRACTION * far;
        double b = LIMIT_FRACTION * far;
        if (Double.isNaN(d) || d < 0) {
            CLAMPED.incrementAndGet();
            return 0.0;
        }
        if (d <= a) {
            return d;
        }
        if (Double.isInfinite(d)) {
            return b;
        }
        double span = b - a;
        double t = d - a;
        return a + span * t / (t + span);
    }

    /**
     * Compresses a view-space point radially: {@code p' = p * d' / d}, written to {@code out[0..2]}. The direction is
     * kept. A zero point stays at zero. A non-finite component is clamped to a zero point and counted.
     */
    public static void compressView(double x, double y, double z, double depthFar, double[] out) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            CLAMPED.incrementAndGet();
            out[0] = 0.0;
            out[1] = 0.0;
            out[2] = 0.0;
            return;
        }
        double d = Math.sqrt(x * x + y * y + z * z);
        if (Double.isInfinite(d)) {
            CLAMPED.incrementAndGet();
            out[0] = 0.0;
            out[1] = 0.0;
            out[2] = 0.0;
            return;
        }
        if (d == 0.0) {
            out[0] = 0.0;
            out[1] = 0.0;
            out[2] = 0.0;
            return;
        }
        double scale = compress(d, depthFar) / d;
        out[0] = x * scale;
        out[1] = y * scale;
        out[2] = z * scale;
    }

    /** Number of inputs that were clamped or replaced since the process started. */
    public static long clampedInputs() {
        return CLAMPED.get();
    }

    private static int clampChunks(int chunks) {
        if (chunks < 0) {
            CLAMPED.incrementAndGet();
            return 0;
        }
        return chunks;
    }

    private static double clampDepth(double depthFar) {
        if (Double.isNaN(depthFar) || depthFar < MIN_DEPTH_FAR) {
            CLAMPED.incrementAndGet();
            return MIN_DEPTH_FAR;
        }
        if (depthFar > MAX_DEPTH_FAR) {
            CLAMPED.incrementAndGet();
            return MAX_DEPTH_FAR;
        }
        return depthFar;
    }
}
