package org.realisticworldgen.client;

/** The least gap, in game ticks, between two voices from one class of atmosphere sound.
 *
 *  Each class has its own gate and its own timestamp, so a drip never waits behind a bird, and a bird does not hold a
 *  drip back. A gap that has gone backwards -- the clock jumped when the player changed world -- opens the gate at once
 *  rather than silencing the class until the old time catches up. */
final class VoiceGate {
    private final int gap;
    private long last;
    private boolean spoken;

    VoiceGate(int gap) {
        if(gap<0) throw new IllegalArgumentException("A voice gap cannot be negative: "+gap);
        this.gap=gap;
    }

    /** Whether a voice of this class may be raised at {@code now}. */
    boolean open(long now) {
        return !spoken||now<last||now-last>=gap;
    }

    /** Records that a voice of this class was raised at {@code now}. */
    void mark(long now) {
        last=now;
        spoken=true;
    }
}
