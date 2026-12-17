package org.realisticworldgen.client.clouds;

/**
 * The one tuning class of the cloud-continuity fix (CLOUD-SMOOTHING.md): how long things fade, and how fast the renderer's
 * own drift follows a changing wind. Pure constants and two pure helpers, so tests and previews share the numbers.
 */
public final class CloudSmoothing {
    /** Time constant of the renderer drift's low-pass over the packet drift, in ticks (R2). */
    public static final double DRIFT_TAU_TICKS = 600;
    /** A new object, and an object whose part came back empty or was forgotten, fades over this many ticks (R1). */
    public static final double FADE_IN_TICKS = 60, FADE_OUT_TICKS = 60;
    /** A level-of-detail swap cross-fades over this many ticks (R1). */
    public static final double LOD_FADE_TICKS = 40;
    /** A same-level rebuild cross-fades (over {@link #FADE_IN_TICKS}) only if the object's previous swap is this old. */
    public static final double SAME_LEVEL_FADE_MIN_GAP_TICKS = 120;
    /**
     * Rebuild intervals of a live source (CR22), in ticks: near tiles and storms every 80 (longer than the
     * {@link #FADE_IN_TICKS} fade that each rebuild runs, so a rebuild finds the last fade finished), outer tiles at most
     * every 400.
     */
    public static final long LIVE_NEAR_INTERVAL = 80, LIVE_OUTER_MAX_INTERVAL = 400;
    /** Fade levels are quantised to this many steps (the shader's per-pixel fade noise is continuous, so a step is 1.6% of the pixels: 64 steps look smooth). */
    public static final int LEVEL_STEPS = 64;

    private CloudSmoothing() {}

    /** Progress {@code 0..1} of a fade that started at {@code start} and lasts {@code ticks}, at game time {@code now}. */
    public static double progress(double start, double now, double ticks) {
        double p = (now - start) / ticks;
        return p > 0 ? (p < 1 ? p : 1) : 0;
    }

    /** A fade level snapped down to {@link #LEVEL_STEPS}; exactly 1 stays 1 (the shader then keeps every cell). */
    public static float snap(double level) {
        return level >= 1 ? 1f : (float) (Math.floor(level * LEVEL_STEPS) / LEVEL_STEPS);
    }
}
