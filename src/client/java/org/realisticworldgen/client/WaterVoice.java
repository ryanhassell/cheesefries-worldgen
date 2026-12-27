package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;

/** R242, R396 and R379. One continuous voice of moving water, standing where the water is.
 *
 *  Moving water does not make one-shots. A waterfall is a sound that is simply ON for as long as the water is falling,
 *  and the mod's other sounds -- a gulp, a crack, a bird -- cannot be used for it: a roar played as repeated one-shots
 *  pulses, and a player hears the repeat within seconds. So this is a LOOPING instance that the game's own sound engine
 *  keeps running, positioned at the plunge, the rapid or the break making it.
 *
 *  What it adds over a plain looping instance is the two things a water voice needs and vanilla's has no way to do:
 *
 *  <ul>
 *  <li>IT RAMPS. The volume walks toward whatever {@link #want} was last told, {@link #STEP} a tick, so a fall that
 *      comes into hearing swells rather than switching on, one that goes out of it dies away, and a player who swims
 *      under the curtain hears the old voice fade out before the underwater voice rises.
 *  <li>IT FOLLOWS. The position is written every tick, so a voice can be moved from one foot of a fall to the nearer one
 *      as a player walks along it without being stopped and started, which would be audible.
 *  </ul>
 *
 *  Two ways to let go, because they mean different things. {@link #release} says the key is no longer wanted at all: the
 *  voice fades out and stops as soon as it is silent, so it frees its streaming channel within about a second. {@link #hold}
 *  says the owner still wants the voice but has nothing to play at the moment (a storm between gusts): the voice stays
 *  silent for {@link LoopingVoice#SILENT_STOP} ticks so it can come back without starting another beside it. Streamed
 *  water loops share a small pool of channels, so a voice nobody wants must never hold one for the hold's length.
 *
 *  It is on the AMBIENT channel, so the player's own sliders decide the rest, and it is entirely client-side: the server
 *  is never told a waterfall is making a noise. It may start silent; see {@link LoopingVoice}. */
final class WaterVoice extends LoopingVoice {
    /** How fast the volume walks toward what it has been asked for: about a second from silence to full. */
    static final float STEP=.045F;
    /** At or below this the voice is silent for every purpose, and may be stopped. */
    static final float SILENT=.002F;
    private float want;
    private boolean released;
    private int differentFor;

    WaterVoice(SoundEvent sound,double x,double y,double z,float pitch,RandomSource random) {
        super(sound,SoundSource.AMBIENT,random);
        this.x=x;this.y=y;this.z=z;
        this.pitch=pitch;
        volume=0;
        looping=true;
        delay=0;
        // Attenuation is the game's own linear falloff, which is what every other positioned sound in the world uses;
        // how far the voice actually carries is set by the volume it is asked for, not by a rule of its own.
        relative=false;
    }

    /** A source can stay put while the listener crosses its curtain or a new survey changes its sound.
     *  A running stream cannot change clips. Fade it out before the owner starts the new one in its slot. */
    void follow(WaterVoices.Source source) {
        if(!getIdentifier().getPath().equals(source.sound())) {
            if(++differentFor>source.switchDelay()) release();
            return;
        }
        differentFor=0;
        want(source.x(),source.y(),source.z(),source.volume(),source.pitch());
    }

    /** Where it is and how loud it should be. Called every tick while its cause holds. */
    void want(double x,double y,double z,float volume,float pitch) {
        this.x=x;this.y=y;this.z=z;
        this.pitch=pitch;
        want=volume;
        released=false;
    }
    /** The owner still wants this voice but has nothing to play now. Silent, it is kept {@link LoopingVoice#SILENT_STOP}
     *  ticks, so a later {@link #want} takes the same voice back up rather than starting a new one. */
    void hold() {want=0;}
    /** The key is no longer wanted. Fades out and stops as soon as it is silent; a later {@link #want} starts it back up. */
    void release() {want=0;released=true;}
    boolean gone() {return isStopped();}

    /** One tick of the ramp: the volume moves toward {@code want} by at most {@link #STEP}. */
    static float walk(float volume,float want) {return volume+Math.clamp(want-volume,-STEP,STEP);}

    /** Whether a voice that has just been ramped should stop now: it is silent, and either nobody wants it any more or
     *  it has been held silent for the whole hold. A voice that is still wanted never stops. */
    static boolean stopsNow(boolean released,boolean heldLongEnough,float volume) {
        return volume<=SILENT&&(released||heldLongEnough);
    }

    @Override void step() {
        if(Minecraft.getInstance().level==null) {stop();return;}
        ramp();
    }

    void ramp() {
        volume=walk(volume,want);
        boolean heldLong=silentLongEnough(want);
        if(stopsNow(released,heldLong,volume)) {volume=0;stop();}
    }
}
