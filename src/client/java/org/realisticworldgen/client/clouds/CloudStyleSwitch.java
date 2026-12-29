package org.realisticworldgen.client.clouds;

import org.realisticworldgen.client.clouds.CloudOptionValues.CloudDetail;
import org.realisticworldgen.client.clouds.CloudOptionValues.CloudStyle;
import org.realisticworldgen.client.clouds.CloudOptionValues.Reason;
import org.realisticworldgen.client.clouds.CloudOptionValues.Status;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * The decisions of the cloud style router (CLOUD-RENDERER.md 2.5, 3.3 and 3.4; task CR20), free of the game so they are
 * tested without it. {@link CloudStyleRouter} feeds it one {@link Inputs} per {@code prepare} hook and does what it says:
 * prepare the {@link #active()} and {@link #pending()} backends, draw only the active one, show the {@link Notice}s as
 * toasts, publish the {@link Status} to the option label, and clear the shared tile store after a teardown.
 *
 * <p><b>Which style is drawn.</b> The wanted style is the chosen one, or style A when vanilla's Clouds is FAST (at Detail
 * Low: {@link #effectiveDetail}). A style that failed this session is skipped down the fallback chain ({@link #next}):
 * C to B on a discrete graphics card and to A on an integrated or CPU device, B to A, and A to nothing (no clouds at all,
 * never vanilla's). A failure is a backend that could not be created (a pipeline did not compile, or the style is not
 * built), one that gives up on its own budget ({@link Backends#fallbackReason}), or one that threw. It holds for the game
 * session; choosing the style again in the option ({@link #retry}) clears it and tries again.
 *
 * <p><b>Switching without a restart</b> (3.4). While the new style's shaders compile, the old style keeps drawing, or
 * the next available style on a fresh join. Only after compilation does the new backend become {@link #pending()}.
 * It is prepared every frame so its worker meshes the
 * near tiles first, while the old one keeps drawing. It takes over only after its first uploads
 * ({@link Backends#nearReady}). A stalled replacement is retired, leaving the current sky in place.
 * With nothing drawing yet (a world join, or after a teardown) the new backend is active at once.
 *
 * <p><b>Teardown.</b> Leaving a planet level, or a change of the {@code context} (the level, or the cloud source's id),
 * closes every backend; {@link #takeTornDown()} then tells the router to free the shared tile store. On the next planet
 * frame the wanted backend is created afresh, which also precompiles its pipelines at world join.
 *
 * <p>Render thread only, except {@link #retry}, which only posts a request. Nothing here throws.
 *
 * @param <B> the backend type
 */
public final class CloudStyleSwitch<B> {
    /** Target delay for a style change. Passing it is diagnostic only, never a reason to draw an empty sky. */
    public static final long HANDOVER_MILLIS = 2000;
    /** Stop running two backends if the replacement still has no complete view after ten seconds. */
    public static final long WARMUP_LIMIT_MILLIS = 10_000;
    private static final String STALLED_REASON = "the cloud worker did not finish in time";

    /** The graphics card class that decides where style C falls (2.4, 2.5). */
    public enum Device {
        DISCRETE, INTEGRATED, OTHER;

        /** Integrated and CPU devices step style C straight down to A. */
        boolean weak() {
            return this == INTEGRATED;
        }

        /** From the name of the graphics backend's device type: {@code INTEGRATED} and {@code CPU} are weak,
         *  {@code DISCRETE} is discrete, anything else (VIRTUAL, OTHER, unknown, null) is OTHER. */
        public static Device of(String deviceType) {
            if ("INTEGRATED".equals(deviceType) || "CPU".equals(deviceType)) {
                return INTEGRATED;
            }
            return "DISCRETE".equals(deviceType) ? DISCRETE : OTHER;
        }
    }

    /** A ready backend, a reason for failure, or a request to poll again next frame while shaders compile. */
    public record Created<B>(B backend, String failure) {
        public static <B> Created<B> of(B backend) {
            return backend == null ? failed("it could not be created") : new Created<>(backend, null);
        }

        public static <B> Created<B> failed(String why) {
            return new Created<>(null, why == null || why.isBlank() ? "it could not start" : why);
        }

        public static <B> Created<B> notYet() {
            return new Created<>(null, null);
        }

        public boolean waiting() {
            return backend == null && failure == null;
        }
    }

    /** The router's side: creating, asking and closing backends. None of these may throw out (the router catches). */
    public interface Backends<B> {
        /** Creates the backend once all its pipelines are ready (render thread, no pass open). */
        Created<B> create(CloudStyle style);

        /** Whether the hidden backend can take over on the next frame. */
        boolean nearReady(B backend);

        /** Non-null when the backend gives up for the session (over budget after its own step-down), with the reason. */
        String fallbackReason(B backend);

        /** Frees the backend's GPU objects (called from prepare, where no pass is open). */
        void close(B backend);

        /** A held failure of this style was cleared by choosing it again: forget remembered compile failures. */
        default void retried(CloudStyle style) {}
    }

    /**
     * One frame's inputs. {@code planet}: the level is a planet level; {@code fast}: vanilla's Clouds is FAST;
     * {@code context}: changes with the level or the cloud source; {@code nowMillis}: a monotonic clock in milliseconds.
     */
    public record Inputs(boolean planet, boolean fast, CloudStyle chosen, long context, long nowMillis, Device device) {
        public Inputs {
            if (chosen == null) {
                chosen = CloudStyle.VANILLA_EVOLVED;
            }
            if (device == null) {
                device = Device.OTHER;
            }
        }
    }

    /** A fallback the player is told about once, as a toast: {@code failed} could not run, {@code effective} is drawn
     *  instead (null: nothing is drawn). */
    public record Notice(CloudStyle chosen, CloudStyle failed, CloudStyle effective, String detail) {}

    private final Backends<B> backends;
    private final Map<CloudStyle, String> failures = new EnumMap<>(CloudStyle.class);
    private final ConcurrentLinkedQueue<CloudStyle> retries = new ConcurrentLinkedQueue<>();
    private final List<B> broken = new ArrayList<>();
    private final List<Notice> notices = new ArrayList<>();
    /** Failures from {@link #fail}, told at the next update, once the style drawn instead is known. */
    private final List<Failure> unreported = new ArrayList<>();
    private B active, pending;
    private CloudStyle activeStyle, pendingStyle;
    private CloudStyle stalled;
    private long pendingSince;
    private long pausedWarmupMillis = -1;
    private long context;
    private boolean haveContext, tornDown;
    private Status status = Status.unchanged(CloudStyle.VANILLA_EVOLVED);
    private long switches, teardowns, timedOut;
    private long lastSwitchMillis = -1;

    public CloudStyleSwitch(Backends<B> backends) {
        if (backends == null) {
            throw new IllegalArgumentException("the style switch needs its backends");
        }
        this.backends = backends;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Rules
    // ---------------------------------------------------------------------------------------------------------------

    /** The next style down the fallback chain (2.5), or null after A: C to B (A on a weak device), B to A. */
    public static CloudStyle next(CloudStyle failed, Device device) {
        if (failed == null) {
            return null;
        }
        return switch (failed) {
            case SOFT_VOLUMETRIC -> device != null && device.weak() ? CloudStyle.VANILLA_EVOLVED : CloudStyle.PUFFY_VOXEL;
            case PUFFY_VOXEL -> CloudStyle.VANILLA_EVOLVED;
            case VANILLA_EVOLVED -> null;
        };
    }

    /** The detail the backends use: Low under vanilla's FAST clouds (3.3), the chosen detail otherwise. */
    public static CloudDetail effectiveDetail(boolean fast, CloudDetail chosen) {
        if (fast) {
            return CloudDetail.LOW;
        }
        return chosen == null ? CloudDetail.MEDIUM : chosen;
    }

    /** The style that should draw for these inputs and the failures held now, or null when none can. */
    public CloudStyle target(Inputs in) {
        return available(in.fast() ? CloudStyle.VANILLA_EVOLVED : in.chosen(), in.device());
    }

    private CloudStyle available(CloudStyle s, Device device) {
        while (s != null && failures.containsKey(s)) {
            s = next(s, device);
        }
        return s;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The frame
    // ---------------------------------------------------------------------------------------------------------------

    /** Asks to retry a style (the player chose it again). Any thread; applied at the next {@link #update}. */
    public void retry(CloudStyle style) {
        if (style != null) {
            retries.add(style);
        }
    }

    // Vanilla skips prepare while Clouds is Off. Preserve the time already spent
    // warming this replacement, since it cannot drain uploads until prepare resumes.
    void pauseWarmup(long lastFrameMillis) {
        if (pending != null && pausedWarmupMillis < 0) {
            pausedWarmupMillis = Math.max(0, lastFrameMillis - pendingSince);
        }
    }

    /** Runs the decisions of one frame (render thread, from the prepare hook, no pass open). */
    public void update(Inputs in) {
        if (pausedWarmupMillis >= 0) {
            pendingSince = in.nowMillis() - pausedWarmupMillis;
            pausedWarmupMillis = -1;
        }
        closeBroken();
        for (CloudStyle s; (s = retries.poll()) != null; ) {
            if (s == stalled) stalled = null;
            if (failures.remove(s) != null) {
                backends.retried(s);
            }
        }
        if (!in.planet()) {
            // Other dimensions keep vanilla clouds and nothing of ours: free everything until a planet level returns.
            if (active != null || pending != null) {
                teardown();
            }
            haveContext = false;
            status = Status.unchanged(in.chosen());
            return;
        }
        if (haveContext && context != in.context()) {
            teardown();
        }
        haveContext = true;
        context = in.context();

        List<Failure> failedNow = new ArrayList<>(unreported);
        unreported.clear();
        if (pending != null) {
            String why = askFallback(pending);
            if (why != null) {
                failedNow.add(hold(pendingStyle, why));
                closeQuietly(pending);
                pending = null;
                pendingStyle = null;
            }
        }
        if (active != null && !failures.containsKey(activeStyle)) {
            String why = askFallback(active);
            if (why != null) {
                // It keeps drawing until its replacement has the near ring, like any switch.
                failedNow.add(hold(activeStyle, why));
            }
        }

        CloudStyle target = target(in);
        boolean preparing = false;
        while (true) {
            if (target != stalled || active == null) stalled = null;
            if (stalled != null) {
                target = activeStyle;
                break;
            }
            if (target == null) {
                closePending();
                if (active != null) {
                    closeQuietly(active);
                    active = null;
                    activeStyle = null;
                }
                break;
            }
            if (target == activeStyle) {
                closePending();
                break;
            }
            if (target == pendingStyle) {
                long elapsed = in.nowMillis() - pendingSince;
                // A failed active renderer leaves nothing to preserve. Treat its replacement like a fresh join.
                if (active == null || nearReady(pending)) {
                    if (elapsed >= HANDOVER_MILLIS) timedOut++;
                    swap(in.nowMillis());
                } else if (elapsed >= WARMUP_LIMIT_MILLIS) {
                    timedOut++;
                    stalled = pendingStyle;
                    failedNow.add(new Failure(stalled, STALLED_REASON));
                    closePending();
                    target = activeStyle;
                }
                break;
            }
            closePending();
            Created<B> made = create(target);
            if (made.waiting()) {
                // Do not start the replacement's mesh timer or hold a failure while its shader is compiling.
                preparing |= target == in.chosen();
                if (active != null) {
                    target = activeStyle;
                    break;
                }
                target = available(next(target, in.device()), in.device());
                continue;
            }
            if (made.backend() == null) {
                failedNow.add(hold(target, made.failure()));
                target = available(next(target, in.device()), in.device());
                continue;
            }
            if (active == null) {
                active = made.backend();
                activeStyle = target;
                switches++;
                lastSwitchMillis = 0;
            } else {
                pending = made.backend();
                pendingStyle = target;
                pendingSince = in.nowMillis();
            }
            break;
        }
        for (Failure f : failedNow) {
            notices.add(new Notice(in.chosen(), f.style(), target, f.detail()));
        }
        status = preparing && activeStyle != null
                ? new Status(in.chosen(), activeStyle, Reason.PREPARING, "") : statusFor(in, target);
    }

    /**
     * A backend threw (possibly inside a render pass): it is dropped now, its style held as failed, and it is closed at
     * the next {@link #update}, where no pass is open. Unknown backends are ignored.
     */
    public void fail(B backend, String detail) {
        if (backend == null) {
            return;
        }
        String why = detail == null || detail.isBlank() ? "it failed while drawing" : detail;
        if (backend == active) {
            unreported.add(hold(activeStyle, why));
            broken.add(active);
            active = null;
            activeStyle = null;
        } else if (backend == pending) {
            unreported.add(hold(pendingStyle, why));
            broken.add(pending);
            pending = null;
            pendingStyle = null;
        }
    }

    /** Closes every backend (disconnect). Held failures stay: they are for the game session. */
    public void forget() {
        closeBroken();
        teardown();
        haveContext = false;
        tornDown = false;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Reads
    // ---------------------------------------------------------------------------------------------------------------

    /** The backend that draws, or null. */
    public B active() {
        return active;
    }

    public CloudStyle activeStyle() {
        return activeStyle;
    }

    /** The backend being warmed up for a switch (prepared, not drawn), or null. */
    public B pending() {
        return pending;
    }

    public CloudStyle pendingStyle() {
        return pendingStyle;
    }

    /** What the option label shows: chosen, drawn and why. */
    public Status status() {
        return status;
    }

    /** The failure held for a style, or null. */
    public String failure(CloudStyle style) {
        return style == null ? null : failures.get(style);
    }

    /** Notices since the last call, oldest first; the list is the caller's. */
    public List<Notice> takeNotices() {
        if (notices.isEmpty()) {
            return List.of();
        }
        List<Notice> out = List.copyOf(notices);
        notices.clear();
        return out;
    }

    /** Whether a teardown happened since the last call (the router then frees the shared tile store). */
    public boolean takeTornDown() {
        boolean t = tornDown;
        tornDown = false;
        return t;
    }

    /** Backends made active, in all. */
    public long switches() {
        return switches;
    }

    /** Teardowns that closed something. */
    public long teardowns() {
        return teardowns;
    }

    /** Hand-overs that took at least two seconds or stalled. */
    public long timedOut() {
        return timedOut;
    }

    /** How long the last hand-over waited in milliseconds (0 when nothing was drawing), or -1 before any. */
    public long lastSwitchMillis() {
        return lastSwitchMillis;
    }

    // ---------------------------------------------------------------------------------------------------------------

    private record Failure(CloudStyle style, String detail) {}

    private Failure hold(CloudStyle style, String why) {
        String detail = why == null || why.isBlank() ? "it could not start" : why;
        if (style != null) {
            failures.put(style, detail);
        }
        return new Failure(style, detail);
    }

    private Status statusFor(Inputs in, CloudStyle target) {
        if (stalled != null && target != null) {
            return new Status(in.chosen(), target, Reason.FALLBACK, STALLED_REASON);
        }
        if (in.fast()) {
            return new Status(in.chosen(), CloudStyle.VANILLA_EVOLVED, Reason.FAST_CLOUDS, "");
        }
        if (target == in.chosen()) {
            return Status.unchanged(in.chosen());
        }
        String why = failures.get(in.chosen());
        if (target == null) {
            String a = failures.get(CloudStyle.VANILLA_EVOLVED);
            why = (a == null ? "no style could start" : a) + ", so no clouds are drawn at all";
            return new Status(in.chosen(), CloudStyle.VANILLA_EVOLVED, Reason.FALLBACK, why);
        }
        return new Status(in.chosen(), target, Reason.FALLBACK, why == null ? "it could not start" : why);
    }

    private void swap(long now) {
        B old = active;
        active = pending;
        activeStyle = pendingStyle;
        lastSwitchMillis = Math.max(0, now - pendingSince);
        pending = null;
        pendingStyle = null;
        switches++;
        if (old != null) {
            closeQuietly(old);
        }
    }

    private void teardown() {
        pausedWarmupMillis = -1;
        stalled = null;
        boolean any = active != null || pending != null;
        closePending();
        if (active != null) {
            closeQuietly(active);
            active = null;
            activeStyle = null;
        }
        if (any) {
            teardowns++;
        }
        tornDown = true;
    }

    private void closePending() {
        if (pending != null) {
            closeQuietly(pending);
            pending = null;
            pendingStyle = null;
        }
    }

    private void closeBroken() {
        if (broken.isEmpty()) {
            return;
        }
        List<B> list = new ArrayList<>(broken);
        broken.clear();
        for (B b : list) {
            closeQuietly(b);
        }
    }

    private Created<B> create(CloudStyle style) {
        try {
            Created<B> made = backends.create(style);
            return made == null ? Created.failed("it could not be created") : made;
        } catch (RuntimeException e) {
            return Created.failed("it failed to start (" + e.getClass().getSimpleName() + ")");
        }
    }

    private boolean nearReady(B backend) {
        try {
            return backend != null && backends.nearReady(backend);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private String askFallback(B backend) {
        try {
            return backends.fallbackReason(backend);
        } catch (RuntimeException e) {
            return "it failed while checking its budget (" + e.getClass().getSimpleName() + ")";
        }
    }

    private void closeQuietly(B backend) {
        try {
            backends.close(backend);
        } catch (RuntimeException ignored) {
            // A backend that cannot close cleanly is dropped anyway; the store frees its meshes once unseen.
        }
    }
}
