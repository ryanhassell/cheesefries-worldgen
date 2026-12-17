package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import org.realisticworldgen.fabric.RealisticWorldgen;
import java.util.HashSet;
import java.util.Set;

/** A looping ambient voice that the game's sound engine has to actually run.
 *
 *  THE FAULT THIS CLOSES. Vanilla's SoundEngine.play skips any tickable whose volume is zero when it is played, unless the
 *  sound says it may start silent, and it skips it without telling anyone. A voice that begins at zero and is ramped up
 *  later therefore never runs: its tick is never called, and its owner only checks whether the voice has been stopped, so
 *  nothing ever plays it again. Every looping voice of this mod was silent for a whole session for that reason.
 *
 *  So a looping voice here may start silent, is handed to the engine through {@link #start}, and is checked by its owner
 *  through {@link #stalled}: a voice the engine has not run within {@link #START_GRACE} ticks is replaced, not waited on.
 *
 *  A voice wanted at silence is kept for {@link #SILENT_STOP} ticks before it stops itself, so a rain that comes back
 *  within seconds rejoins the voice it had instead of starting another one beside it. */
abstract class LoopingVoice extends AbstractTickableSoundInstance {
    /** Ticks the engine may take to begin a voice, which it does off the calling thread, before the owner gives it up. */
    static final int START_GRACE=40;
    /** Ticks a voice may be wanted at silence before it stops itself. */
    static final int SILENT_STOP=200;
    /** One INFO line per sound per session, the first time the engine actually runs it. */
    private static final Set<String> announced=new HashSet<>();
    private boolean played,heard;
    private long playedAt;
    private int silentFor;

    LoopingVoice(SoundEvent sound,SoundSource source,RandomSource random) {super(sound,source,random);}

    /** The engine may begin this voice silent. {@link #start} is what makes that happen. */
    @Override public final boolean canStartSilent() {return true;}

    /** Hands the voice to the engine. The engine may still refuse it; {@link #stalled} says whether it did. */
    final void start(long now) {
        played=true;
        playedAt=now;
        Minecraft.getInstance().getSoundManager().play(this);
    }

    /** Whether this voice was handed to the engine, the engine is not running it, and the grace has run out. */
    final boolean stalled(long now) {
        return stalled(played,playedAt,now,Minecraft.getInstance().getSoundManager().isActive(this));
    }

    /** Pure form of {@link #stalled(long)}, so the rule can be checked without a game. A clock that has gone backwards
     *  (a younger world, or a level change, after the voice was handed over) counts as stalled at once, because a voice
     *  stamped in a future that the clock never reached is one the engine dropped with the old level. */
    static boolean stalled(boolean played,long playedAt,long now,boolean running) {
        return played&&!running&&(now<playedAt||now-playedAt>START_GRACE);
    }

    /** Ends the voice at once, for an owner that is letting go of it. */
    final void retire() {stop();}

    /** Called by the engine once per tick, and only once the engine has really begun the voice. */
    @Override public final void tick() {
        if(!heard) {
            heard=true;
            String id=getIdentifier().toString();
            if(announced.add(id)) RealisticWorldgen.LOGGER.info("[realistic_worldgen] ambient voice started: {}",id);
        }
        step();
    }

    /** What the voice does each tick while it is running. */
    abstract void step();

    /** Counts how long the owner has wanted this voice at silence, and reports whether that has lasted long enough to stop. */
    final boolean silentLongEnough(float want) {
        silentFor=silentTicks(silentFor,want);
        return silentFor>=SILENT_STOP;
    }

    /** Pure step of the silence count: one more silent tick, capped, or back to zero the moment anything is wanted. */
    static int silentTicks(int previous,float want) {return want<=0?Math.min(previous+1,SILENT_STOP):0;}
}
