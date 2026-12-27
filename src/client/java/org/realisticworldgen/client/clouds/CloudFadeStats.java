package org.realisticworldgen.client.clouds;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The cloud-fade diagnostic (CL-17): {@code /planetclouds stats on|off}. While on, every {@link #INTERVAL_NANOS} (5 s) each cloud
 * style backend writes one line to latest.log with the whole-object fades it started in that interval by cause, the objects
 * dissolving right now, and the environment (view lag, steering wind, drift speed). Off by default, and while off nothing is
 * counted, no object is walked and no line is built: every call site first asks {@link #enabled()}, one volatile read.
 *
 * <p>Causes (what makes a cloud object fade whole, as opposed to only the faces that differ):
 * <ul>
 *   <li>{@link Cause#NEW}: a new object in range fades in.</li>
 *   <li>{@link Cause#LEFT_EDGE} / {@link Cause#LEFT_INSIDE}: the worker forgot an object (it left the range, the 64-cell
 *       packet cap, or the window) and it faded out; "inside" when it was still drawn at half strength or more, i.e. far from
 *       the range edge: the suspicious ones.</li>
 *   <li>{@link Cause#EMPTY}: a rebuild came back with no faces for a part that was on screen, so it faded out.</li>
 *   <li>{@link Cause#RETURN}: an object fading out came back and the fade turned round (a blink: EMPTY or LEFT, then back).</li>
 *   <li>{@link Cause#LOD}: a level-of-detail change cross-faded the whole object.</li>
 *   <li>{@link Cause#LIVE_WHOLE}: a live same-level rebuild fell back to a whole-object cross-fade (no face match).</li>
 *   <li>{@link Cause#HAND_OVER}: a live rebuild handed over (only the faces that differ dither); the line counts the faces.</li>
 *   <li>{@link Cause#DROPPED_LIVE}: a live rebuild dropped because the last one was still fading in.</li>
 *   <li>{@link Cause#REBUILT} / {@link Cause#UNCHANGED}: parts the worker delivered, and those among them whose mesh did not change (no fade).</li>
 * </ul>
 * Pure (no Minecraft types): tested headless.
 */
public final class CloudFadeStats {
    /** Why an object fades. */
    public enum Cause { NEW, LEFT_EDGE, LEFT_INSIDE, EMPTY, RETURN, LOD, LIVE_WHOLE, HAND_OVER, DROPPED_LIVE, REBUILT, UNCHANGED }

    /** Interval between lines, in nanoseconds. */
    public static final long INTERVAL_NANOS = 5_000_000_000L;
    /** An object retired while drawn at this share of full strength or more counts as "left inside the range". */
    public static final double INSIDE_FADE = 0.5;

    private static volatile boolean enabled;
    private static volatile Supplier<String> environment = () -> "";
    private static volatile Consumer<String> sink = line -> {};
    private static final Map<String, Long> LAST = new java.util.concurrent.ConcurrentHashMap<>();
    /** CM-1: faces added plus removed by hand-overs and fades since the start (always counted, so the GATE can diff it over a window). */
    private static final java.util.concurrent.atomic.AtomicLong FACE_FLIPS = new java.util.concurrent.atomic.AtomicLong();

    /** CM-3: the cloud map's statistics line, registered by style A's backend (empty when none), for the GATE log and the stats window. */
    private static volatile Supplier<String> mapLine = () -> "";

    public static synchronized void mapLine(Supplier<String> line) {
        mapLine = line == null ? () -> "" : line;
    }

    /** Release the closing backend without unregistering a replacement that already owns the line. */
    public static synchronized void clearMapLine(Supplier<String> owner) {
        if (mapLine == owner) mapLine = () -> "";
    }

    public static String mapLine() {
        return mapLine.get();
    }

    private CloudFadeStats() {}

    /**
     * CM-1 (the GATE, CLOUD-MAP 2.12): counts {@code faces} faces that appeared or vanished on screen. Fed by every hand-over
     * ({@code added + removed} faces), every fade-in, fade-out and whole-tile cross-fade (the faces of the versions that fade).
     * Unlike the tally it counts whether or not the stats lines are on.
     */
    public static void flips(long faces) {
        if (faces > 0) {
            FACE_FLIPS.addAndGet(faces);
        }
    }

    private static final java.util.concurrent.atomic.AtomicLongArray FLIPS_BY_CAUSE =
            new java.util.concurrent.atomic.AtomicLongArray(Cause.values().length);

    /** {@link #flips(long)} attributed to a cause, so the GATE can say which fades make up a window's flips. */
    public static void flips(Cause cause, long faces) {
        if (faces > 0) {
            FLIPS_BY_CAUSE.addAndGet(cause.ordinal(), faces);
        }
        flips(faces);
    }

    /** The running per-cause totals of {@link #flips(Cause, long)}, indexed by {@link Cause#ordinal()}. */
    public static long[] flipsByCause() {
        long[] r = new long[Cause.values().length];
        for (int i = 0; i < r.length; i++) {
            r[i] = FLIPS_BY_CAUSE.get(i);
        }
        return r;
    }

    /** The running total of {@link #flips}; the GATE reads it before and after a window and takes the difference. */
    public static long faceFlips() {
        return FACE_FLIPS.get();
    }

    public static boolean enabled() {
        return enabled;
    }

    /** Turns the diagnostic on or off; turning it on starts every style's interval afresh. */
    public static void enabled(boolean on) {
        enabled = on;
        LAST.clear();
    }

    /** The client wires the environment (view lag, steering wind, drift speed) and the log sink once. */
    public static void wire(Supplier<String> env, Consumer<String> out) {
        environment = env == null ? () -> "" : env;
        sink = out == null ? line -> {} : out;
    }

    /** One style's fade counts over an interval; written only while {@link #enabled()}. */
    public static final class Tally {
        private final long[] counts = new long[Cause.values().length];
        private long faces, changed;

        /** Counts one fade of {@code cause}. */
        public void add(Cause cause) {
            if (enabled) {
                counts[cause.ordinal()]++;
            }
        }

        /** Counts one hand-over of {@code total} faces of which {@code differ} dither. */
        public void handOver(int total, int differ) {
            if (enabled) {
                counts[Cause.HAND_OVER.ordinal()]++;
                faces += total;
                changed += differ;
            }
        }

        public long count(Cause cause) {
            return counts[cause.ordinal()];
        }

        public long faces() {
            return faces;
        }

        public long changedFaces() {
            return changed;
        }

        /** Clears the counts (after a line). */
        public void reset() {
            java.util.Arrays.fill(counts, 0);
            faces = 0;
            changed = 0;
        }
    }

    /** What one style's object set holds right now. */
    public record Snapshot(int objects, int fadingIn, int fadingOut, int handingOver, int crossFading) {
        int dissolving() {
            return fadingIn + fadingOut + handingOver + crossFading;
        }
    }

    /** The line of one style: pure formatting. */
    public static String line(String style, double seconds, Tally t, Snapshot s, String env) {
        StringBuilder b = new StringBuilder(260);
        b.append("[cloudstats] style ").append(style).append(String.format(Locale.ROOT,
                " (%.1f s): objects=%d dissolving=%d (fade-in %d, fade-out %d, hand-over %d, cross-fade %d)",
                seconds, s.objects(), s.dissolving(), s.fadingIn(), s.fadingOut(), s.handingOver(), s.crossFading()));
        b.append(" | new=").append(t.count(Cause.NEW));
        b.append(" left=").append(t.count(Cause.LEFT_EDGE) + t.count(Cause.LEFT_INSIDE))
                .append(" (inside range ").append(t.count(Cause.LEFT_INSIDE)).append(')');
        b.append(" emptied=").append(t.count(Cause.EMPTY));
        b.append(" returned=").append(t.count(Cause.RETURN));
        b.append(" lod=").append(t.count(Cause.LOD));
        b.append(" liveWholeTile=").append(t.count(Cause.LIVE_WHOLE));
        b.append(" liveHandOvers=").append(t.count(Cause.HAND_OVER)).append(" (faces ").append(t.changedFaces()).append('/')
                .append(t.faces()).append(" dither)");
        b.append(" droppedLive=").append(t.count(Cause.DROPPED_LIVE));
        b.append(" | rebuilt parts=").append(t.count(Cause.REBUILT)).append(" unchanged=").append(t.count(Cause.UNCHANGED));
        if (env != null && !env.isEmpty()) {
            b.append(" | ").append(env);
        }
        return b.toString();
    }

    /**
     * Called by a style backend every frame (render thread): when stats are on and the interval has passed, writes the style's
     * line, resets its tally and returns it; null otherwise. {@code snapshot} is only called when a line is due.
     */
    public static String maybeLog(String style, long nowNanos, Tally tally, Supplier<Snapshot> snapshot) {
        if (!enabled) {
            return null;
        }
        Long last = LAST.get(style);
        if (last == null) {
            LAST.put(style, nowNanos);
            return null;
        }
        if (nowNanos - last < INTERVAL_NANOS) {
            return null;
        }
        LAST.put(style, nowNanos);
        String line = line(style, (nowNanos - last) / 1e9, tally, snapshot.get(), environment.get());
        tally.reset();
        sink.accept(line);
        return line;
    }

    /** As {@link #maybeLog} for a style with no object fades (style C): one line saying so, with the environment. */
    public static void maybeLogNote(String style, long nowNanos, String note) {
        maybeLogNote(style, nowNanos, () -> note);
    }

    /** As {@link #maybeLogNote(String, long, String)}; the note is made only when a line is due (it may keep window rates). */
    public static void maybeLogNote(String style, long nowNanos, Supplier<String> noteSupplier) {
        if (!enabled) {
            return;
        }
        Long last = LAST.get(style);
        if (last == null) {
            LAST.put(style, nowNanos);
            return;
        }
        if (nowNanos - last < INTERVAL_NANOS) {
            return;
        }
        LAST.put(style, nowNanos);
        String env = environment.get();
        sink.accept("[cloudstats] style " + style + ": " + noteSupplier.get() + (env.isEmpty() ? "" : " | " + env));
    }

    /** For tests: the counts of a tally by cause. */
    public static Map<Cause, Long> counts(Tally t) {
        Map<Cause, Long> m = new EnumMap<>(Cause.class);
        for (Cause c : Cause.values()) {
            m.put(c, t.count(c));
        }
        return m;
    }
}
