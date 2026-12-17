package org.realisticworldgen.client.clouds;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Far-storm exaggeration (CLOUD-RENDERER.md 1.5, user decision "Yes, exaggerate"). A convective storm further away than
 * {@link #D0} blocks is drawn {@link #factor taller} about its base, so it can be seen coming, and the factor eases back
 * to true size as the storm closes in. Pure: no Minecraft types, so it is testable without the game.
 *
 * <p>Drawing only. Gameplay reads (the base, the ground, the rain foot, thunder timing, the shadow mask) stay at true
 * scale; this class never decides them.
 *
 * <p>Invalid inputs are clamped and counted, never thrown: a NaN or negative distance behaves as "inside D0", and a
 * factor outside [1, {@link #E_MAX}] is clamped. {@link #clampedInputs()} reports how often that happened.
 */
public final class FarStormScale {
    /** Distance in blocks inside which storms are drawn at true scale. */
    public static final double D0 = 2_500.0;
    /** Exponent of the far stretch; below 1, so the apparent height grows as a storm approaches. */
    public static final double P = 0.66;
    /** Largest display factor. */
    public static final double E_MAX = 4.0;
    /** Distance in blocks at which the factor reaches {@link #E_MAX}: D0 * E_MAX^(1/P), about 20.42 km. */
    public static final double CAP_DISTANCE = D0 * StrictMath.pow(E_MAX, 1.0 / P);

    private static final AtomicLong CLAMPED = new AtomicLong();

    private FarStormScale() {}

    /**
     * The display factor E(d) for a horizontal distance {@code d} in blocks from the camera to the storm centre.
     * 1 for d up to {@link #D0}, then {@code min(E_MAX, (d / D0)^P)}. Infinity gives {@link #E_MAX}.
     */
    public static double factor(double d) {
        if (Double.isNaN(d) || d < 0) {
            CLAMPED.incrementAndGet();
            return 1.0;
        }
        if (d <= D0) {
            return 1.0;
        }
        return Math.min(E_MAX, StrictMath.pow(d / D0, P));
    }

    /** The horizontal stretch for a display factor: {@code sqrt(E)}, so turrets and the shaft widen but stay round. */
    public static double horizontalFactor(double e) {
        return Math.sqrt(clampFactor(e));
    }

    /** Vertical transform about the storm base: {@code y' = baseY + (y - baseY) * E}. */
    public static double stretchY(double y, double baseY, double e) {
        return baseY + (y - baseY) * clampFactor(e);
    }

    /** Horizontal transform about the storm centre: {@code x' = cx + (x - cx) * sqrt(E)}. Use it for z as well. */
    public static double stretchHorizontal(double x, double centre, double e) {
        return centre + (x - centre) * horizontalFactor(e);
    }

    /** Number of inputs that were clamped or replaced since the process started (NaN, negative or out-of-range). */
    public static long clampedInputs() {
        return CLAMPED.get();
    }

    private static double clampFactor(double e) {
        if (Double.isNaN(e) || e < 1.0) {
            CLAMPED.incrementAndGet();
            return 1.0;
        }
        if (e > E_MAX) {
            CLAMPED.incrementAndGet();
            return E_MAX;
        }
        return e;
    }
}
