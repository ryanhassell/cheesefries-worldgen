package org.realisticworldgen.client;

/**
 * The cloud space's drift under the live atmosphere (P2-5): the steering wind at the camera, integrated over the weather
 * tick, so the puffs move at exactly the wind the sampler advects the cover with (V, not 2V). It is continuous: the wind is
 * applied for the real (fractional) time since the last call and nothing resets at a packet. It does not low-pass the wind,
 * because the atmosphere's wind is already continuous (the 600-tick low pass of the legacy feed would make the puffs lag
 * the cover they stand on). A step longer than {@link #MAX_STEP_TICKS} (a clock jump) moves nothing. Pure.
 */
public final class AtmosphereCloudDrift {
    /** The longest step that integrates; a longer one is a clock jump and only re-anchors. */
    public static final double MAX_STEP_TICKS = 40;

    private double tick = Double.NaN, x, z;

    /** Advances to {@code tick} under the wind (blocks per tick). The same tick again is a no-op. */
    public void advance(double tick, double windX, double windZ) {
        if (!Double.isFinite(tick)) {
            return;
        }
        if (Double.isFinite(this.tick)) {
            double dt = tick - this.tick;
            if (dt > 0 && dt <= MAX_STEP_TICKS && Double.isFinite(windX) && Double.isFinite(windZ)) {
                x += windX * dt;
                z += windZ * dt;
            }
        }
        this.tick = tick;
    }

    /** Forgets everything (a new source). */
    public void reset() {
        tick = Double.NaN;
        x = 0;
        z = 0;
    }

    public double x() {
        return x;
    }

    public double z() {
        return z;
    }
}
