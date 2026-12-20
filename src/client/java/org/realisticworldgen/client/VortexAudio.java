package org.realisticworldgen.client;

import net.minecraft.client.multiplayer.ClientLevel;
import org.realisticworldgen.fabric.MaterialSounds;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.sounds.SoundSource;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.planet.atmosphere.VortexView;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;

import java.util.ArrayList;
import java.util.List;

/** Uses the same pair of client weather frames as the visible funnels. */
final class VortexAudio implements AirEffect {
    private final List<VortexView> views=new ArrayList<>();
    private final VortexAudioLaws mix=new VortexAudioLaws();
    private final double[] sides=new double[2];
    private AirLoopVoice roar,howl;
    private ClientLevel level;
    private long last=Long.MIN_VALUE,nextDebris;

    @Override public String name(){return "vortex audio";}
    @Override public double want(Air.State s){return 0;}
    @Override public void emit(Air.State s,double share){}

    @Override public void voice(Air.State s) {
        if(level!=s.level) {
            level=s.level;
            last=Long.MIN_VALUE;
            nextDebris=0;
        }
        if(last==s.time)return;
        last=s.time;
        boolean live=AtmosphereFacade.active(s.level)&&AtmosphereView.ready()&&!s.underwater&&!s.underground;
        if(!live&&roar==null&&howl==null)return;
        views.clear();
        double wind=0,health=0;
        boolean wrapped=false;
        if(live) {
            var pair=AtmosphereView.pair();
            wind=20*AtmosphereView.player().feet().windSpeed();
            health=AtmosphereView.healthFade();
            wrapped=WeatherSampler.wrapSides(AtmosphereView.newest(),sides);
            WeatherSampler.vortices(pair.a(),pair.b(),s.x,s.z,VortexAudioLaws.RANGE,AtmosphereView.weatherTick(0),views);
        }
        mix.mix(views,s.x,s.z,wrapped?sides[0]:0,wrapped?sides[1]:0,wind,health,s.skyOpen,s.underwater,s.underground);
        roar=drive(roar,s,"weather.tornado.roar",mix.roar,mix.pitch,mix.dx,mix.dz);
        howl=drive(howl,s,"weather.hurricane.howl",mix.howl,1,0,0);
        if(mix.debris>0&&s.time>=nextDebris) {
            nextDebris=s.time+10+s.random.nextInt(21);
            double a=s.random.nextDouble()*2*Math.PI;
            var key=s.random.nextBoolean()?BlockSoundSets.WOOD:BlockSoundSets.GRAVEL;
            var sound=MaterialSounds.get(s.level,key).breakSound();
            if(sound.isEmpty())return;
            s.level.playLocalSound(s.x+4*Math.cos(a),s.y,s.z+4*Math.sin(a),sound.get().value(),SoundSource.WEATHER,
                    (float)(.22*mix.debris),.83F+.28F*s.random.nextFloat(),false);
        }
    }

    private static AirLoopVoice drive(AirLoopVoice voice,Air.State s,String key,double gain,double pitch,double x,double z) {
        if(gain<=0&&(voice==null||voice.gone(s.time)))return null;
        // The playing voice applies the 0.02 gain limit once per sound tick, including while fading out.
        return AirLoopVoice.drive(voice,AtmosphereContent.sound(key).value(),s,(float)gain,(float)pitch,
                StormAudioLaws.SLEW,true,x,z);
    }
}
