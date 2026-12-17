package org.realisticworldgen.client;

/** One thing that can be in the air, plugged into {@link Air}.
 *
 *  An effect never decides for itself how much it may draw and never scans the world for what {@link Air.State} already
 *  holds. It answers two questions: how many particles it would like this tick given that state, and -- once the budget has
 *  been shared out and its bid possibly cut -- where they go.
 *
 *  {@link #want} is the cheap half and is called every tick for every effect, live or not, so it must start with the
 *  conditions that cost nothing (the state's own fields) and only then do any looking of its own; an effect whose cause is
 *  not present returns 0 and has cost one branch. Any scanning an effect genuinely needs -- a sweep for waterfall feet, a
 *  search for a hole in a roof -- belongs behind a gate of its own inside {@code want}, at a few columns a tick, in the
 *  manner of {@link WaterfallSpray}. */
public interface AirEffect {
    /** For reports and for reading a stack trace; never shown to a player. */
    String name();
    /** Particles this effect would like this tick, as a real number. Zero means its cause does not hold and it draws
     *  nothing; a fraction under one means it wants one every few ticks, which {@link Air#count} spends as a chance. */
    double want(Air.State state);
    /** Spend {@code share} particles, which is the bid after the tick's budget has been shared out and so is never more
     *  than what {@link #want} asked for and is often less. Thin, do not skip: an effect cut to a fifth shows a fifth of
     *  its particles spread over the same volume, not a fifth of its volume. */
    void emit(Air.State state,double share);
    /** The most of one tick's budget this effect may take, so that no single effect can starve the rest of the air. */
    default double cap() {return 48;}
    /** Anything this effect has to SAY, once a tick, whatever the particle budget did.
     *
     *  Sound is not a particle and must not come out of the particle budget: a player who has turned particles down has
     *  not asked for silence, and a storm that thins the dust must not also thin the thunder. So a voice is called for
     *  every effect every tick regardless of what it bid, and what stops sounds piling into noise is
     *  {@link Air#speak}'s own gap rather than the budget. */
    default void voice(Air.State state) {}
}
