package org.realisticworldgen.client;

/** When a looping voice that the mod handed to the sound engine has been dropped without anyone being told.
 *
 *  The engine can drop an instance without ever calling its {@code stop()}: when the player leaves a world, on a resource
 *  reload, on a sound-device change, or when it refuses a channel. An owner that only asks "has it stopped?" then waits
 *  for ever. So an owner also asks whether the engine is still running the voice it handed over, and gives it up once
 *  the engine has had {@link #START_GRACE} ticks to begin it, or at once when the game clock has gone backwards to a new world.
 *  Pure, so the rule can be checked without a game. */
final class LoopStall {
    /** Ticks the engine may take to begin a voice, which it does off the calling thread, before its owner gives it up. */
    static final long START_GRACE=40;
    private LoopStall() {}

    /** Whether the voice was handed to the engine, the engine is not running it now, and either the grace has run out or
     *  the game clock has gone backwards. A backwards clock means the player has moved to a world with an earlier game
     *  time, so a voice the engine dropped on leaving the old world would otherwise stay silent until the new clock caught
     *  up. A voice the engine still runs is never a stall, so this cannot duplicate a live loop. */
    static boolean stalled(boolean played,long playedAt,long now,boolean running) {
        return played&&!running&&(now<playedAt||now-playedAt>START_GRACE);
    }
}
