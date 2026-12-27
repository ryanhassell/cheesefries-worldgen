package org.realisticworldgen.client;

import net.minecraft.sounds.SoundSource;
import org.realisticworldgen.fabric.AtmosphereContent;

/** The roar of a blizzard and of a sandstorm: one loop for each, swelling with the storm, and grains thrown at the player.
 *
 *  Each storm has its own loop so the two never fight over one volume, and each loop is driven by the same event state the
 *  sky and the fog already read, so the sound is never louder than what the player sees. It owns no particles. */
final class StormRoar implements AirEffect {
    /** How far from the player a grain may be thrown, in blocks, horizontally. */
    static final double GRAIN_REACH=6;
    static final float SNOW_PITCH=.8F,SAND_PITCH=.7F;
    private AirLoopVoice blizzard,sandstorm;
    private final StormRoarAudio.SandGrains grains=new StormRoarAudio.SandGrains();

    @Override public String name(){return "storm roar";}
    @Override public double want(Air.State s){return 0;}
    @Override public void emit(Air.State s,double share){}

    /** The blowing-snow strength the event gives, 0 to 1; none under water or without an event. */
    static double snowStrength(org.realisticworldgen.planet.WeatherEventState event,boolean underwater) {
        return !underwater&&event!=null?BlizzardFogPolicy.strength(event):0;
    }
    /** The blowing-dust strength the event gives, 0 to 1; none under water or without an event. */
    static double dustStrength(org.realisticworldgen.planet.WeatherEventState event,boolean underwater) {
        return dustStrength(event,SandLook.wallStrength(),SandLook.fogShare(),underwater);
    }
    /** The same wall-tied reading the fog takes: silent while the wall is far off and the air is clear, full once it has arrived, event over the player or not. */
    static double dustStrength(org.realisticworldgen.planet.WeatherEventState event,double wallStrength,double fogShare,boolean underwater) {
        return !underwater?SandstormFogPolicy.driven(event,wallStrength,fogShare):0;
    }
    /** The loop volume target for a storm of {@code strength}: what {@link #voice} hands the loop. */
    static double roarTarget(double strength,boolean skyOpen,boolean underground) {
        return StormRoarAudio.target(strength,skyOpen,underground);
    }

    static double localDust(Air.State s,org.realisticworldgen.planet.WeatherEventState event) {
        return DustTransition.blocked(s,event)?0:dustStrength(event,s.underwater);
    }

    @Override public void voice(Air.State s) {
        var event=LocalWeatherView.events(s.level);
        double snow=snowStrength(event,s.underwater),dust=localDust(s,event);
        if(sandstorm!=null&&DustTransition.blocked(s,event)) {
            sandstorm.stopNow();
            sandstorm=null;
        }
        blizzard=drive(blizzard,s,"weather.blizzard.roar",(float)roarTarget(snow,s.skyOpen,s.underground),SNOW_PITCH);
        sandstorm=drive(sandstorm,s,"weather.sandstorm.roar",(float)roarTarget(dust,s.skyOpen,s.underground),SAND_PITCH);
        if(s.underwater||s.underground||!(snow>0||dust>0))return;
        // END_LEVEL_TICK continues during /tick freeze. Keep the loops responsive,
        // but throw no fresh grains until the simulation takes a step.
        if(!s.level.tickRateManager().runsNormally())return;
        float hush=s.skyOpen?1:(float)StormRoarAudio.INDOOR;
        if(snow>0&&s.random.nextDouble()<StormRoarAudio.grainChance(snow,StormRoarAudio.BLIZZARD_GRAINS_PER_SECOND))
            grain(s,"weather.blizzard.grain",.15F*hush,.6F+.2F*s.random.nextFloat());
        if(dust>0&&grains.play(s.levelEpoch,s.time,dust,s.random.nextDouble()))
            grain(s,"weather.sandstorm.grain",StormRoarAudio.SAND_GAIN*hush,
                    StormRoarAudio.SAND_MIN_PITCH+.12F*s.random.nextFloat());
    }

    /** Keeps one loop playing at {@code target}, starting it when needed and letting it fade out and stop at zero. */
    private static AirLoopVoice drive(AirLoopVoice voice,Air.State s,String sound,float target,float pitch) {
        return AirLoopVoice.drive(voice,AtmosphereContent.sound(sound).value(),s,target,pitch);
    }

    /** One grain, thrown from a random point near the player's eyes. */
    private static void grain(Air.State s,String sound,float volume,float pitch) {
        double x=s.x+(s.random.nextDouble()*2-1)*GRAIN_REACH;
        double z=s.z+(s.random.nextDouble()*2-1)*GRAIN_REACH;
        double y=s.y+(s.random.nextDouble()*2-1)*2;
        s.level.playLocalSound(x,y,z,AtmosphereContent.sound(sound).value(),SoundSource.WEATHER,volume,pitch,false);
    }
}
