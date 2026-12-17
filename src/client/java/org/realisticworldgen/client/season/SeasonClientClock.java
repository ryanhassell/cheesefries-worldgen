package org.realisticworldgen.client.season;

import org.realisticworldgen.fabric.season.SeasonClockPackets;
import org.realisticworldgen.fabric.season.Seasons;

/** The client's season clock (SEASONS.md 3.1): the last {@code season_clock_v1} and the game time it arrived at.
 *  Between packets the season tick is {@code seasonTick + rate * (clientGameTime - gameTimeAtReceipt)}; while the server is
 *  catching up it is held at the last value, because the server's processed tick is then racing ahead in bursts that a
 *  steady extrapolation would only contradict. One immutable state behind a volatile reference. */
public final class SeasonClientClock implements Seasons.ClientClock {
    public static final SeasonClientClock INSTANCE = new SeasonClientClock();

    /** What one packet said, with the client game time at which it arrived. */
    public record State(long seasonTick, long gameTimeAtReceipt, int rateMilli, boolean catchingUp, boolean effectsEnabled) {}

    private static volatile State state;

    private SeasonClientClock() {}

    /** Called by the receiver (and by tests) with the client's game time at receipt. */
    public static void accept(SeasonClockPackets.Payload payload, long clientGameTime) {
        state = payload == null ? null : new State(payload.seasonTick(), clientGameTime, payload.rateMilli(),
                payload.catchingUp(), payload.effectsEnabled());
    }

    /** Called on disconnect: the next world must not inherit this world's clock. */
    public static void forget() {
        state = null;
    }

    public static State state() {
        return state;
    }

    /** The extrapolated season tick of {@code s} at {@code clientGameTime}; exact integer arithmetic, never earlier than the packet. */
    public static long extrapolate(State s, long clientGameTime) {
        if (s.catchingUp() || s.rateMilli() == 0) return s.seasonTick();
        long elapsed = Math.max(0L, clientGameTime - s.gameTimeAtReceipt());
        return s.seasonTick() + Math.floorDiv(elapsed * s.rateMilli(), 1000L);
    }

    @Override public boolean present() {return state != null;}
    @Override public long tick(long clientGameTime) {
        var s = state;
        return s == null ? 0L : extrapolate(s, clientGameTime);
    }
    @Override public int rateMilli() {
        var s = state;
        return s == null ? 1000 : s.rateMilli();
    }
    @Override public boolean catchingUp() {
        var s = state;
        return s != null && s.catchingUp();
    }
    @Override public boolean effectsEnabled() {
        var s = state;
        return s == null || s.effectsEnabled();
    }
}
