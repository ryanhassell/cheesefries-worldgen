package org.realisticworldgen.client;

/** CL-12: the rate gate of the "[atmosphere] view holding/extrapolating N ticks behind" client log line. Pure (no Minecraft types), so it
 *  is unit tested. {@code behind} is the weather tick the view shows minus the tick of the newest held frame: the lateness the timeline
 *  covers by extrapolating (up to {@link #JUMP_TICKS}) or by holding the newest pair (past it). The line is written at most once per
 *  {@link #INTERVAL_TICKS} game ticks, and again at once when the state changes from extrapolating to holding. */
final class AtmosphereLagLog {
    /** A view this many ticks behind the newest frame is worth a line (a frame is published every 20 ticks, so 20 is normal). */
    static final long QUIET_TICKS = 40;
    /** The timeline's {@code JUMP_TICKS}: past it nothing is extrapolated, the newest pair is held. */
    static final long JUMP_TICKS = 200;
    static final long INTERVAL_TICKS = 1_200;

    private long lastLog = Long.MIN_VALUE;
    private boolean lastHolding;

    /** The line to write at game tick {@code game} for a view {@code behind} ticks behind, or null for none. */
    String line(long game, double behind) {
        if (!(behind > QUIET_TICKS)) return null;
        boolean holding = behind > JUMP_TICKS;
        boolean due = lastLog == Long.MIN_VALUE || game < lastLog || game - lastLog >= INTERVAL_TICKS || (holding && !lastHolding);
        if (!due) return null;
        lastLog = game;
        lastHolding = holding;
        return "[atmosphere] view " + (holding ? "holding" : "extrapolating") + " " + Math.round(behind) + " ticks behind";
    }

    void reset() {
        lastLog = Long.MIN_VALUE;
        lastHolding = false;
    }
}
