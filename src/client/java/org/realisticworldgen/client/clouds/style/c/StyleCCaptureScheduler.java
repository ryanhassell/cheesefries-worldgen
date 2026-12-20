package org.realisticworldgen.client.clouds.style.c;

/**
 * Schedules the time-sliced Style C captures (CL-13): at most one capture is in flight, a request made meanwhile is
 * remembered once (a second request while one is queued changes nothing), and a capture is handed over only when it is
 * complete, so a half capture is never returned. Render thread only; no locking.
 *
 * @param <C> what the caller froze when it started the capture (drift, tiers, source id), returned with the result
 */
final class StyleCCaptureScheduler<C> {
    /** A finished capture and the context it was started with. */
    record Done<C>(StyleCScene.Capture capture, C context, int slices, long maxSliceNanos, long totalNanos) {
    }

    private StyleCScene.SlicedCapture active;
    private C context;
    private boolean queued;

    /** Whether a capture is being worked on. */
    boolean busy() {
        return active != null;
    }

    /** The capture in flight, or null. */
    StyleCScene.SlicedCapture activeCapture() {
        return active;
    }

    /** Whether a request is waiting for the in-flight capture to finish. */
    boolean queued() {
        return queued;
    }

    /** Asks for another capture: it waits when one is in flight (at most one request waits). */
    void request() {
        queued = true;
    }

    /** Takes the waiting request (true if there was one). */
    boolean takeQueued() {
        boolean q = queued;
        queued = false;
        return q;
    }

    /** Starts a capture; refused (false) while one is in flight, which keeps running untouched. */
    boolean start(StyleCScene.SlicedCapture capture, C ctx) {
        if (active != null) {
            return false;
        }
        active = capture;
        context = ctx;
        return true;
    }

    /**
     * Gives the in-flight capture one time slice.
     *
     * @return the finished capture, or null while it is incomplete or none runs
     */
    Done<C> advance(long budgetNanos) {
        return advance(budgetNanos, Double.NaN, Double.NaN);
    }

    Done<C> advance(long budgetNanos, double driftX, double driftZ) {
        StyleCScene.SlicedCapture a = active;
        if (a == null || !a.step(budgetNanos, driftX, driftZ)) {
            return null;
        }
        Done<C> done = new Done<>(a.result(), context, a.slices(), a.maxSliceNanos(), a.totalNanos());
        active = null;
        context = null;
        return done;
    }

    /** Drops the in-flight capture and the waiting request (a new source). */
    void clear() {
        active = null;
        context = null;
        queued = false;
    }
}
