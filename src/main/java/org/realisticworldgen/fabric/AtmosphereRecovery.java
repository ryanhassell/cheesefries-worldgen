package org.realisticworldgen.fabric;

/**
 * When and from what a failed atmosphere engine is rebuilt (LW-24). Pure: no Minecraft, no clock, no state of its own; the
 * worker keeps one {@link State} per level and asks the functions here.
 *
 * <p>The whole schedule: a failed engine is rebuilt at most once per game hour ({@link #RETRY_TICKS} after the failure was
 * seen). Attempt 1 starts from the last saved payload (and is jumped to the current weather tick, so there is no catch-up
 * through the dry window); attempt 2 and every later one start fresh from climatology. There is no per-day cap, no reset
 * after a healthy stretch and no payload quarantine. A level failed by a {@link VirtualMachineError} is never rebuilt
 * automatically ({@link #NEVER}): the JVM is not trustworthy, so only {@code /planet atmosphere restart} rebuilds it, and
 * that begins again at attempt 1.
 */
public final class AtmosphereRecovery {
    /** One game hour: the shortest time between a failure and the rebuild it causes. */
    public static final long RETRY_TICKS = 72_000L;
    /** No retry is scheduled (the run is healthy, or a rebuild has just been made). */
    public static final long NONE = Long.MIN_VALUE;
    /** A retry that never comes by itself (a {@link VirtualMachineError}). */
    public static final long NEVER = Long.MAX_VALUE;

    private AtmosphereRecovery() {}

    /** What a rebuilt engine starts from. */
    public enum Source { SAVED_PAYLOAD, CLIMATOLOGY }

    /**
     * @param attempts       rebuilds made since the server started or the last operator restart
     * @param nextRetryTick  game tick of the next automatic rebuild, {@link #NONE} or {@link #NEVER}
     */
    public record State(int attempts, long nextRetryTick) {}

    public static State initial() {
        return new State(0, NONE);
    }

    /**
     * The failure of the run was seen at game tick {@code now}. Idempotent while a retry is already scheduled, so the worker
     * may call it on every pass. A fatal failure schedules {@link #NEVER}.
     */
    public static State failed(State s, long now, boolean fatal) {
        if (s.nextRetryTick() != NONE) return s;
        return new State(s.attempts(), fatal ? NEVER : now + RETRY_TICKS);
    }

    /** Whether the automatic rebuild is due at game tick {@code now}. */
    public static boolean due(State s, long now) {
        return s.nextRetryTick() != NONE && s.nextRetryTick() != NEVER && now >= s.nextRetryTick();
    }

    /** What the next rebuild starts from: the saved payload for attempt 1, climatology for attempt 2 onward. */
    public static Source sourceFor(State s) {
        return s.attempts() == 0 ? Source.SAVED_PAYLOAD : Source.CLIMATOLOGY;
    }

    /** The state after a rebuild was made: one more attempt, nothing scheduled. */
    public static State attempted(State s) {
        return new State(s.attempts() + 1, NONE);
    }

    /** The state after an operator restart: the count begins again, so the rebuild starts from the saved payload. */
    public static State operatorRestart() {
        return initial();
    }

    /** The sentence the operator message and the join line carry about the next retry. */
    public static String retryText(State s, long now) {
        if (s.nextRetryTick() == NEVER) {
            return "it is not rebuilt automatically; an operator can run /planet atmosphere restart";
        }
        if (s.nextRetryTick() == NONE) return "";
        long ticks = Math.max(0, s.nextRetryTick() - now);
        long minutes = (ticks + 1_199) / 1_200;
        return "it will be rebuilt in about " + minutes + " game minute" + (minutes == 1 ? "" : "s")
                + " (game tick " + s.nextRetryTick() + "), or at once with /planet atmosphere restart";
    }
}
