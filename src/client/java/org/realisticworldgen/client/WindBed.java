package org.realisticworldgen.client;

import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.planet.Noise;

/** The wind you can hear. A loop that rises and falls with the planet's own wind where the player stands, breathed on by
 *  a gust envelope, and hushed under a roof. It owns no particles and never speaks through the ambient gate: a loop is
 *  not a voice that takes its turn, it is the air itself. */
final class WindBed implements AirEffect {
    private static final long GUST_SEED=9019;
    private static final double GUST_PERIOD=240;
    private AirLoopVoice voice;

    @Override public String name(){return "wind bed";}
    @Override public double want(Air.State s){return 0;}
    @Override public void emit(Air.State s,double share){}

    @Override public void voice(Air.State s) {
        // Where the live atmosphere is the authority, StormAudio plays the wind bed; this one only fades out what it had.
        if(StormAudio.authority(s.level)){
            if(voice!=null)voice=AirLoopVoice.drive(voice,AtmosphereContent.sound("weather.wind.bed").value(),s,0f,1f);
            return;
        }
        double metres=WindAudio.metresPerSecond(s.wind);
        double gust=WindAudio.gust(Noise.value(GUST_SEED,s.x/512,s.time/GUST_PERIOD,s.z/512));
        // The bed is the planet's own wind, so it plays only where the planet's sample is authoritative. Elsewhere the
        // wind is the vanilla fallback, and a bed would sing a breeze that is not there.
        float target=s.underwater||!s.localWeather?0:(float)WindAudio.target(metres,s.skyOpen,s.underground,gust);
        voice=AirLoopVoice.drive(voice,AtmosphereContent.sound("weather.wind.bed").value(),s,target,
            (float)WindAudio.pitch(metres,s.skyOpen,s.underground));
    }
}
