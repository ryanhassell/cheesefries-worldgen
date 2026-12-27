package org.realisticworldgen.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;

/** A quiet player-following loop for a weather layer whose loudness follows the air: the wind bed and the storm roars.
 *
 *  It is the rain loop's pattern with three changes. It can start silent: vanilla skips a sound whose first volume is zero,
 *  so a loop that is born quiet would otherwise never play at all. It eases both volume and pitch by at most
 *  {@link WindAudio#STEP} a tick, so a gust swells rather than snapping, and it is born at the pitch it is wanted at, so
 *  no loop slides down into place when it starts. And its owner can tell when the engine has dropped it without a word,
 *  which it does on leaving a world or a reload: {@link #gone(long)} and {@link LoopStall}, and {@link #drive} replaces it. */
final class AirLoopVoice extends AbstractTickableSoundInstance {
    private float wantVolume,wantPitch;
    private boolean played;
    private long playedAt;
    /** The most volume and pitch may move in one tick; {@link WindAudio#STEP} unless the owner slews its own gain. */
    private double step=WindAudio.STEP;

    AirLoopVoice(SoundEvent sound,RandomSource random,float startPitch) {
        super(sound,SoundSource.WEATHER,random);
        looping=true;
        delay=0;
        volume=0;
        pitch=startPitch;
        wantPitch=startPitch;
        relative=false;
    }

    /** Keeps one loop at the wanted level. Silence fades it. Otherwise it is kept if the engine still runs it, and a new
     *  voice is started in its place when there is none, when it has stopped itself, or when the engine dropped it. */
    static AirLoopVoice drive(AirLoopVoice voice,SoundEvent sound,Air.State s,float volume,float pitch) {
        return drive(voice,sound,s,volume,pitch,WindAudio.STEP,false,0,0);
    }

    /** {@link #drive(AirLoopVoice,SoundEvent,Air.State,float,float)} for a loop that slews its own gain at {@code step} a
     *  tick, and that is placed away from the player and must still be heard there: {@code unattenuated} drops the
     *  distance falloff (the position still pans it), as thunder's one-shots do. {@code dx,dz} place it that far from the
     *  player's eyes. */
    static AirLoopVoice drive(AirLoopVoice voice,SoundEvent sound,Air.State s,float volume,float pitch,double step,boolean unattenuated,double dx,double dz) {
        if(volume<=0) {
            if(voice!=null)voice.fade();
            return voice;
        }
        if(voice==null||voice.gone(s.time)) {
            voice=new AirLoopVoice(sound,s.random,pitch);
            voice.step=step;
            if(unattenuated)voice.attenuation=net.minecraft.client.resources.sounds.SoundInstance.Attenuation.NONE;
            voice.want(s.x+dx,s.y,s.z+dz,volume,pitch);
            voice.start(s.time);
            return voice;
        }
        voice.want(s.x+dx,s.y,s.z+dz,volume,pitch);
        return voice;
    }

    /** Hands the voice to the engine and records when, so its owner can tell a voice the engine has dropped. The engine
     *  may still refuse it; {@link #gone(long)} says so once the grace has run out. */
    void start(long now) {
        played=true;
        playedAt=now;
        Minecraft.getInstance().getSoundManager().play(this);
    }

    void want(double x,double y,double z,float volume,float pitch) {
        this.x=x;this.y=y;this.z=z;
        wantVolume=volume;wantPitch=pitch;
        // Before the voice has any sound, its pitch is the pitch it is wanted at: an eased pitch would slide down into it.
        if(this.volume<=0)this.pitch=pitch;
    }
    void fade(){wantVolume=0;}
    /** A displaced weather source must not follow the player through a snow line. */
    void stopNow(){volume=wantVolume=0;stop();}

    /** Whether the voice has ended, or the engine has dropped it. A voice that is only waiting for the engine is not gone. */
    boolean gone(long now) {
        return isStopped()||LoopStall.stalled(played,playedAt,now,Minecraft.getInstance().getSoundManager().isActive(this));
    }

    /** Without this vanilla never starts a loop whose first volume is zero, and a wind bed is always born at zero. */
    @Override public boolean canStartSilent(){return true;}

    @Override public void tick() {
        var level=Minecraft.getInstance().level;
        if(level==null){stop();return;}
        tickInLevel(level);
    }

    void tickInLevel(ClientLevel level) {
        // The sound engine still ticks existing loops when the guard skips their Air.tick owner.
        if(ClientAtmosphereGuard.disabled()&&AtmosphereFacade.active(level)){stopNow();return;}
        volume=(float)WindAudio.ease(volume,wantVolume,step);
        pitch=(float)WindAudio.ease(pitch,wantPitch,step);
        if(wantVolume==0&&volume<=.002F){volume=0;stop();}
    }
}
