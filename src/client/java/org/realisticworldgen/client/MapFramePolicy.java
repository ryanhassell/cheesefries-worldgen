package org.realisticworldgen.client;

import net.minecraft.util.ARGB;
import org.realisticworldgen.atlas.MapCamera;
import org.realisticworldgen.atlas.MapRaster;

/** Canvas policy. Camera motion is independent of raster cadence and atlas page arrival. */
final class MapFramePolicy {
    private MapFramePolicy() {}

    static final long SETTLE_NS = 300_000_000L;

    static int resolution(int physical) {
        return physical >= 512 ? MapRaster.MAX_TEXTURE : physical >= 256 ? 512 : 256;
    }

    private static final long GLOBE_NS = 50_000_000L;

    static long interval(MapRaster.Camera cam) {
        return cam.regional() ? 66_666_667L : GLOBE_NS;
    }

    /** Pace submissions, without charging a completed rotation twice for the previous raster.
     *  Target 30 updates/s with headroom. A costly raster or upload restores the normal
     *  cadence immediately. Recover gradually so alternating heavy/light poses do not oscillate. */
    static final class RotationPace {
        private static final long FAST_NS=33_000_000L;
        private long period=GLOBE_NS, uploadGap=GLOBE_NS, lastMotion;

        // Polling a 50 ms deadline at 65 Hz can turn every interval into 61.5 ms.
        // Carry at most one 60 Hz refresh of lateness across consecutive turns.
        // Never bank idle time or compress a costly upload or a slow raster.
        private long late, floor=GLOBE_NS;
        private boolean continuous;

        long delay() {return Math.max(floor,period-late);}

        void submitted(boolean turning,long elapsed) {
            long missed=elapsed-delay();
            late=turning&&continuous&&missed>=0&&missed<FAST_NS
                    ?Math.min(missed,GLOBE_NS/3):0;
            continuous=turning;
        }

        boolean active(Source wanted,Source shown,boolean moving,long now) {
            if(!wanted.rotatesFrom(shown)) {
                lastMotion=late=0;
                continuous=false;
                return false;
            }
            if(moving) lastMotion=now;
            // Finish the drag at the same cadence for at most one normal interval.
            // This never relaxes Source.usable's exact-pose check on release.
            return moving || lastMotion!=0 && now-lastMotion<GLOBE_NS;
        }

        void record(long raster,long upload) {
            // While accelerating, reserve a third of the worker and all but 5% of the
            // upload thread. Keep the normal 50 ms limit on expensive machines.
            uploadGap=Math.max(uploadGap-4_000_000L, Math.clamp(20*upload,FAST_NS,GLOBE_NS));
            period=Math.max(period-4_000_000L, Math.max(uploadGap,Math.clamp(raster+raster/2,FAST_NS,GLOBE_NS)));
            // Keep at least 20% headroom on a shortened interval. A raster
            // taking 40 ms or more therefore gets no catch-up at all.
            floor=Math.max(uploadGap, Math.min(GLOBE_NS,raster+raster/4));
            if(floor==GLOBE_NS) {
                late=0;
                continuous=false;
            }
        }

        long period() {return period;}
        long uploadGap() {return uploadGap;}
    }

    /** Avoid filling the one worker with the penultimate pose of a slow zoom.
     *  The camera still advances on every draw. Never postpone first paint,
     *  a new atlas or a continuing stream of input. */
    static final class ZoomFinish {
        private static final long LOOKAHEAD_NS = 33_000_000L;
        private static final double SNAP = 1e-3;
        private static final double NEAR = SNAP * Math.exp(MapCamera.EASE_RATE * LOOKAHEAD_NS / 1e9);
        private long step, waitingSince;
        private double target;

        void input(MapCamera camera, boolean zoomOnly, long now) {
            step = zoomOnly ? now : 0;
            waitingSince = 0;
            target = camera.targetSpan();
        }

        boolean defer(MapCamera camera, Source wanted, Source uploaded, long lastRaster, long now) {
            if (step == 0 || now - step < 100_000_000L || now - step > 1_000_000_000L
                    || lastRaster < 50_000_000L || camera.targetSpan() != target || !camera.moving()
                    || uploaded == null || uploaded.atlas != wanted.atlas || uploaded.revision != wanted.revision
                    || !compatible(uploaded.camera, wanted.camera)) return false;
            // MapCamera.update eases log span at EASE_RATE, snapping at 1e-3.
            double residual = Math.abs(Math.log(camera.span() / target));
            if (residual <= SNAP || residual >= NEAR) return false;
            // A tick just before a draw still sees the previous span. Allow one
            // tick of slack, but do not wait indefinitely for a camera update.
            if (waitingSince == 0) waitingSince = now;
            return now - waitingSince < LOOKAHEAD_NS + 50_000_000L;
        }
    }

    /** Repeated wheel, pinch or keyboard inputs can snap to successive targets,
     *  even when easing is enabled. Only distinct poses on the same view count. */
    static final class StepMotion {
        // A 10 Hz wheel can advance again before the previous raster is ready.
        // Recognize spaced steps without extending preview time after the last input.
        private static final long REPEAT_NS = 150_000_000L;
        private static final long ACTIVE_NS = 75_000_000L;
        private MapRaster.Camera last;
        private long time;
        private boolean repeated, pending;

        // An eased input sets a target first. Observe the actual pose only
        // after camera.update, even if the worker is busy at that point.
        void pending(boolean animated) { pending = animated; }

        boolean settled(MapCamera camera) {
            if (!pending) return false;
            pending = false;
            return !camera.moving();
        }

        void note(MapRaster.Camera pose, long now) {
            if (pose.equals(last)) return;
            repeated = last != null && compatible(last, pose) && now - time < REPEAT_NS;
            last = pose;
            time = now;
        }

        boolean active(MapRaster.Camera pose, long now) {
            return repeated && now - time < ACTIVE_NS && pose.equals(last);
        }
    }

    // Compare the immutable atlas by identity. Never walk thousands of samples on the GUI thread.
    record Source(Object atlas, MapRaster.Camera camera, int revision) {
        boolean matches(Source other) {
            return other != null && atlas == other.atlas && revision == other.revision && camera.equals(other.camera);
        }

        boolean rotatesFrom(Source other) {
            return !camera.regional() && other!=null && atlas==other.atlas && revision==other.revision
                    && compatible(camera,other.camera) && !camera.equals(other.camera);
        }

        boolean usable(Source wanted, Source uploaded, boolean moving) {
            if (atlas != wanted.atlas || revision != wanted.revision || matches(uploaded)) return false;
            var goal = wanted.camera;
            if (camera.equals(goal)) return true;
            if (!moving || !compatible(camera, goal)) return false;
            // A slow worker must still make progress during a continuous drag, never step backwards.
            return uploaded == null || !compatible(uploaded.camera, goal)
                    || distance(camera, goal) < distance(uploaded.camera, goal);
        }
    }

    private static boolean compatible(MapRaster.Camera a, MapRaster.Camera b) {
        return a.regional() == b.regional() && a.surface() == b.surface() && a.sea() == b.sea()
                && a.layer() == b.layer() && a.level() == b.level() && a.style().equals(b.style());
    }

    private static double distance(MapRaster.Camera a, MapRaster.Camera b) {
        if (a.regional()) return Math.hypot(WrappedMap.offset(b,a.centerX()-b.centerX()),
                WrappedMap.offset(b,a.centerZ()-b.centerZ())) / b.span()
                + Math.abs(Math.log(a.span()/b.span()));
        return Math.abs(Math.IEEEremainder(a.yaw()-b.yaw(), 2*Math.PI))
                + Math.abs(Math.IEEEremainder(a.pitch()-b.pitch(), 2*Math.PI)) + Math.abs(a.zoom()-b.zoom());
    }

    /** Fractional GUI transform of the committed square. Flat projection is affine. Never warp a globe
     *  or reproject across a distant jump. Measure motion on the same copy of the world as
     *  the terrain, so a short step over a wrapped edge stays a short step. */
    record Preview(double x, double y, double scale) {}
    static Preview preview(MapRaster.Camera bitmap, MapRaster.Camera goal) {
        if (!bitmap.regional() || !compatible(bitmap, goal)) return null;
        double scale = bitmap.span()/goal.span();
        double dx = WrappedMap.offset(goal,bitmap.centerX()-goal.centerX())/goal.span();
        double dz = WrappedMap.offset(goal,bitmap.centerZ()-goal.centerZ())/goal.span();
        if (scale < .8 || scale > 1.5 || Math.abs(dx) > .20 || Math.abs(dz) > .20) return null;
        return new Preview((1-scale)*.5+dx, (1-scale)*.5+dz, scale);
    }

    /** While a regional raster is in flight, remember the last actual input pose
     *  its texture can still display. The old bitmap may already be previewing
     *  beyond the submitted pose when the worker returns. GUI thread only. */
    static final class PendingPreview {
        private MapRaster.Camera pending, last, released;
        private double releaseSpan;

        void begin(MapRaster.Camera bitmap) {
            pending = bitmap.regional() ? bitmap : null;
            last = released = null;
        }

        void release(MapRaster.Camera goal, double targetSpan) {
            // Drag fixes the regional centre immediately. A simultaneous zoom
            // may still be easing toward its final span after button-up.
            released = goal;
            releaseSpan = targetSpan;
        }

        // The extra upload must reach the exact released pose. A partial step
        // could delay reaching the cursor if the next raster completes quickly.
        boolean reachesRelease(MapRaster.Camera bitmap, MapRaster.Camera goal, MapRaster.Camera current) {
            return released != null && pending == bitmap && current != null
                    && compatible(released, goal) && compatible(current, goal)
                    && released.centerX() == goal.centerX() && released.centerZ() == goal.centerZ()
                    && releaseSpan == goal.span() && !bitmap.equals(goal)
                    && preview(bitmap, goal) != null && preview(current, goal) == null;
        }

        void observe(MapRaster.Camera goal) {
            if (pending == null) return;
            if (!compatible(pending, goal)) last = null;
            else if (preview(pending, goal) != null) last = goal;
        }

        MapRaster.Camera handoff(MapRaster.Camera bitmap, MapRaster.Camera goal) {
            if (pending != bitmap || !compatible(bitmap, goal)) return bitmap;
            // A tick may upload before the next draw crosses the preview limit.
            if (preview(bitmap, goal) != null) return goal;
            return last != null && !last.equals(bitmap) && distance(last, goal) < distance(bitmap, goal)
                    ? last : bitmap;
        }
    }

    /** Same conversion as NativeImage.setPixel. The raster owns its output until completion. */
    static int[] nativePixels(int[] pixels) {
        for (int i=0; i<pixels.length; i++) pixels[i]=ARGB.toABGR(pixels[i]);
        return pixels;
    }
}
