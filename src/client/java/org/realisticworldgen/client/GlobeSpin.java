package org.realisticworldgen.client;

import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.atlas.MapRaster;

/** Direct grab followed by a short free rotation. Velocities are radians per second
 * about the same two axes as MapCamera, independent of raster and GUI scale. */
final class GlobeSpin {
    private static final double FILTER_SECONDS = .055, DRAG = 3.5;
    private static final double DEAD_SPEED = .4, MAX_SPEED = 5.5, STOP_SPEED = .025;
    private static final long HOLD_NS = 110_000_000L, STALL_NS = 250_000_000L;
    private boolean held, spinning;
    private long last;
    private double yawRate, pitchRate;

    boolean held() {return held;}
    boolean spinning() {return spinning;}

    void cancel() {
        held = spinning = false;
        yawRate = pitchRate = 0;
    }

    /** Catch the visible globe, even if the renderer is a frame behind the camera. */
    void grab(MapCamera camera, MapRaster.Camera drawn, long now) {
        // A face change or key step can ease past a pole before its raster arrives.
        // Start the drag on the visible side, leaving the zoom target alone.
        boolean catchUp = (spinning || camera.moving()) && drawn != null
                && !drawn.regional() && drawn.surface() == camera.surface();
        cancel();
        if (camera.mode() != MapCamera.Mode.GLOBE) return;
        held = true;
        last = now;
        // A zero turn also stops easing toward a previously selected face.
        MapInteraction.turn(camera, catchUp ? drawn.yaw() - camera.yaw() : 0,
                catchUp ? drawn.pitch() - camera.pitch() : 0);
    }

    void drag(MapCamera camera, double dx, double dy, int size, double sensitivity, long now) {
        if (!held || camera.mode() != MapCamera.Mode.GLOBE) {
            cancel();
            return;
        }
        // Measure the unwrapped input before MapCamera folds pitch at +/- pi.
        double radians = MapInteraction.radiansPerPixel(camera, size, sensitivity);
        double yaw = MapInteraction.horizontal(camera, dx) * radians, pitch = dy * radians;
        MapInteraction.turn(camera, yaw, pitch);
        // Integrate the recent velocity over time, not a fixed number of mouse events.
        // Coalesced events at one timestamp contribute their displacement without a divide by zero.
        double dt = Math.max(0, (now - last) * 1e-9);
        double weight = -Math.expm1(-dt / FILTER_SECONDS);
        double gain = dt == 0 ? 1 / FILTER_SECONDS : weight / dt;
        yawRate = yawRate * (1 - weight) + yaw * gain;
        pitchRate = pitchRate * (1 - weight) + pitch * gain;
        last = now;
    }

    void release(long now, boolean animate) {
        long pause = now - last;
        if (!held || !animate || pause < 0 || pause >= HOLD_NS) {
            cancel();
            return;
        }
        double speed = Math.hypot(yawRate, pitchRate);
        double launch = Math.min(MAX_SPEED, speed * Math.exp(-pause * 1e-9 / FILTER_SECONDS) - DEAD_SPEED);
        if (!(launch > STOP_SPEED)) {
            cancel();
            return;
        }
        yawRate *= launch / speed;
        pitchRate *= launch / speed;
        held = false;
        spinning = true;
        last = now;
    }

    void advance(MapCamera camera, long now, boolean animate) {
        if (!spinning) return;
        long elapsed = now - last;
        if (!animate || camera.mode() != MapCamera.Mode.GLOBE || elapsed < 0 || elapsed > STALL_NS) {
            cancel();
            return;
        }
        if (elapsed == 0) return;
        // Analytic drag integral. Finish at exactly the same angle at all frame rates,
        // retaining the signed angular momentum even when the coast crosses a pole.
        double end = STOP_SPEED / Math.hypot(yawRate, pitchRate);
        double decay = Math.max(end, Math.exp(-DRAG * elapsed * 1e-9));
        double amount = (1 - decay) / DRAG;
        MapInteraction.turn(camera, yawRate * amount, pitchRate * amount);
        if (decay == end) {
            cancel();
            return;
        }
        yawRate *= decay;
        pitchRate *= decay;
        last = now;
    }
}
