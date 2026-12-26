package org.realisticworldgen.client.clouds.style.c;

import org.realisticworldgen.client.clouds.CloudOptionValues.CloudDetail;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.Locale;

public final class StyleCBudget {
    /** The march budget in milliseconds (design 2.4). */
    public static final double BUDGET_MS = 4.0;
    /** A timestamp pair every this many frames. */
    public static final int SAMPLE_EVERY_FRAMES = 30;
    /** The median spans this much visible time between sampled draws. */
    public static final long WINDOW_MS = 2_000;
    /** At least this many samples before a judgement (2 s at 60 fps and every 30 frames is 4). */
    public static final int MIN_SAMPLES = 3;
    /** After a step, samples start again after this long (the new targets and pipelines settle). */
    public static final long SETTLE_MS = 500;
    /** Step caps of the tiers. */
    public static final int CAP_LOW = 128, CAP_MEDIUM = 192, CAP_HIGH = 256;

    /** The march resolution: a divisor of the screen size. */
    public enum Resolution {
        HALF(2), QUARTER(4);

        public final int divisor;

        Resolution(int divisor) {
            this.divisor = divisor;
        }
    }

    /** One frame's march settings. */
    public record Tier(Resolution resolution, int stepCap, boolean airLight, boolean rain) {}

    private final boolean weakDevice;
    private final Deque<long[]> samples = new ArrayDeque<>();
    private CloudDetail detail = CloudDetail.MEDIUM;
    private boolean quarterForced;
    private Tier current;
    private double lastMedianMs = Double.NaN;
    private String fallback;
    private long settleUntil = Long.MIN_VALUE;
    private boolean unsupported;
    private int steps;
    private long lastDrawMs = Long.MIN_VALUE, activeMs, hiddenFrames;
    private boolean lastHidden;

    public StyleCBudget(boolean weakDevice) {
        this.weakDevice = weakDevice;
        current = chooseTier();
    }

    /** A detail change resets the resolution step. The live march always uses the noise atlas. */
    public void detail(CloudDetail d) {
        CloudDetail next = d == null ? CloudDetail.MEDIUM : d;
        if (next != detail) {
            detail = next;
            quarterForced = false;
            current = chooseTier();
            samples.clear();
        }
    }

    /** The same instance is used until the next detail change or automatic step. */
    public Tier tier() {
        return current;
    }

    private Tier chooseTier() {
        boolean quarter = weakDevice || quarterForced || detail == CloudDetail.LOW;
        int cap = quarter ? CAP_LOW : (detail == CloudDetail.HIGH ? CAP_HIGH : CAP_MEDIUM);
        boolean air = detail == CloudDetail.HIGH && !quarter;
        return new Tier(quarter ? Resolution.QUARTER : Resolution.HALF, cap, air, true);
    }

    /** Whether frame {@code frame} takes a timestamp pair. */
    public boolean sampleFrame(long frame) {
        return fallback == null && !unsupported && Math.floorMod(frame, SAMPLE_EVERY_FRAMES) == 0;
    }

    /**
     * Advance only the visible march clock. Keep valid pending queries and votes across a reload,
     * but never issue a query under the loading screen or count that wait as sustained GPU work.
     * Bound each frame's contribution, including stalls shorter than the window. At sustained
     * low FPS three samples still span the window, even if every frame reaches this bound.
     */
    boolean timeDraw(long frame, long nowMs, boolean hidden) {
        if (!lastHidden && lastDrawMs != Long.MIN_VALUE) {
            // A signed nanoTime wrap after conversion to milliseconds cannot undo active time.
            activeMs += Math.clamp(nowMs - lastDrawMs, 0L, WINDOW_MS / SAMPLE_EVERY_FRAMES);
        }
        lastDrawMs = nowMs;
        lastHidden = hidden;
        if (hidden) {
            hiddenFrames++;
            return false;
        }
        return sampleFrame(frame - hiddenFrames);
    }

    /** A prepare without a march pauses an existing run. Preserve the initial query phase during startup. */
    void skippedDraw(long frame, long nowMs) {
        if (lastDrawMs != Long.MIN_VALUE) timeDraw(frame, nowMs, true);
    }

    /** Stamp each query pair on the same visible clock as the tier change. */
    long drawTimeMs() {
        return activeMs;
    }

    boolean readback(Tier measured, double marchMs, long issuedMs) {
        return measured == current && sample(marchMs, issuedMs, activeMs);
    }

    /** A missing pair casts no vote. Retire stale votes after a full window without a usable pair. */
    void unavailable(Tier measured, long issuedMs) {
        if (measured == current && !samples.isEmpty() && issuedMs - samples.peekLast()[0] >= WINDOW_MS) {
            samples.clear();
        }
    }

    /** The device cannot time the march: nothing is judged any more. */
    public void timestampsUnsupported() {
        unsupported = true;
        samples.clear();
    }

    /** Whether the device could not time the march. */
    public boolean unsupported() {
        return unsupported;
    }

    /** A delayed GPU read belongs only to the run that issued it, even if the player switched away and back. */
    boolean sample(Tier measured, double marchMs, long nowMs) {
        return measured == current && sample(marchMs, nowMs);
    }

    /**
     * One immediately available march timing in milliseconds at {@code nowMs}. Returns true when it caused a step down.
     * A non-finite or negative timing is ignored.
     */
    public boolean sample(double marchMs, long nowMs) {
        return sample(marchMs, nowMs, nowMs);
    }

    // Readback can be four samples late. Window the draws that did the work, but start
    // settling when the new tier is actually selected, not when the old draw ran.
    private boolean sample(double marchMs, long issuedMs, long decisionMs) {
        if (fallback != null || unsupported || !(marchMs >= 0) || !Double.isFinite(marchMs) || issuedMs < settleUntil) {
            return false;
        }
        samples.addLast(new long[]{issuedMs, Double.doubleToLongBits(marchMs)});
        long span = issuedMs - samples.peekFirst()[0];
        if (span < WINDOW_MS || samples.size() < MIN_SAMPLES) {
            return false;
        }
        double median = median();
        lastMedianMs = median;
        while (!samples.isEmpty() && issuedMs - samples.peekFirst()[0] > WINDOW_MS) {
            samples.removeFirst();
        }
        if (median <= BUDGET_MS) {
            return false;
        }
        samples.clear();
        settleUntil = decisionMs + SETTLE_MS;
        steps++;
        if (tier().resolution() == Resolution.HALF) {
            quarterForced = true;
            current = chooseTier();
            return true;
        }
        fallback = String.format(Locale.ROOT, "this graphics card took %.1f ms per frame", median);
        return true;
    }

    private double median() {
        double[] v = new double[samples.size()];
        int i = 0;
        for (long[] s : samples) {
            v[i++] = Double.longBitsToDouble(s[1]);
        }
        Arrays.sort(v);
        int n = v.length;
        return n % 2 == 1 ? v[n / 2] : (v[n / 2 - 1] + v[n / 2]) / 2;
    }

    /** Non-null once style C gives up for the session. */
    public String fallbackReason() {
        return fallback;
    }

    /** The last median judged, or NaN. */
    public double lastMedianMs() {
        return lastMedianMs;
    }

    /** Steps taken down the ladder. */
    public int steps() {
        return steps;
    }
}
