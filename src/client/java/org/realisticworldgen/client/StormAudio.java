package org.realisticworldgen.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.sounds.SoundSource;
import org.realisticworldgen.fabric.AtmosphereContent;
import org.realisticworldgen.planet.atmosphere.AtmosphereNow;
import org.realisticworldgen.planet.atmosphere.CellView;
import org.realisticworldgen.planet.atmosphere.GustRing;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;

import java.util.List;

/** The storm's looping sound from the live atmosphere (phase-2 plan P2-10): the heavy rain bed, the roof bed, the distant
 *  roar, the wind bed with its gust onsets and the hail patter. It runs only on planet levels, where the atmosphere
 *  is the weather ({@link #authority}); elsewhere it holds no voice and plays nothing, so vanilla's sound is
 *  what it was. Every gain comes from {@link StormAudioLaws} and every loop moves toward it by at most 0.02 a tick, so a
 *  front arriving swells the rain rather than switching it on. Thunder is {@link Thunder}'s, from the flashes.
 *
 *  It owns no particles. Rain, wind and hail come from the camera and feet scalars of {@link AtmosphereView#player()}, the
 *  gust and the nearest storm core from one {@link AtmosphereView#sampleAt} a tick at the player's eyes. */
final class StormAudio implements AirEffect {
    /** How far toward the nearest storm core the roar is placed. */
    static final double ROAR_PLACE=24;
    /** The metres a second one block a tick is. */
    private static final double MPS_PER_BLOCK_TICK=20;
    /** Indoors the roar and the wind are this fraction as loud. */
    static final double INDOOR=.35,ROAR_INDOOR=.5;

    private AirLoopVoice rain,roof,roar,wind,patter;
    private double gRain,gRoof,gRoar,gWind,gPatter;
    private final StormAudioLaws.GustTrigger gusts=new StormAudioLaws.GustTrigger();
    private final WeatherSample sample=new WeatherSample();
    private Object sourceLevel;
    private long lastTick=Long.MIN_VALUE;

    /** Whether this is a planet level, where the live atmosphere is the weather. Vanilla's weather sound is
     *  silent there and the atmosphere's is played, and until a frame is held there is no weather sound at all. */
    static boolean authority(ClientLevel level) {
        return AtmosphereFacade.active(level);
    }

    @Override public String name(){return "storm audio";}
    @Override public double want(Air.State s){return 0;}
    @Override public void emit(Air.State s,double share){}

    @Override public void voice(Air.State s) {
        if(sourceLevel!=s.level){
            sourceLevel=s.level;
            gRain=gRoof=gRoar=gWind=gPatter=0;
            gusts.reset();
            lastTick=Long.MIN_VALUE;
        }
        if(s.time==lastTick)return;
        lastTick=s.time;
        boolean live=authority(s.level)&&AtmosphereView.ready();
        if(!live&&rain==null&&roof==null&&roar==null&&wind==null&&patter==null)return;

        double rainI=0,hail=0,speed=0,gustMps=0,coreBlocks=0,coreIntensity=0,coreBearing=0,ring=0;
        if(live) {
            AtmosphereNow now=AtmosphereView.player();
            rainI=AtmosphereFacade.rain(now);
            hail=now.camera().hailMm();
            speed=now.feet().windSpeed()*MPS_PER_BLOCK_TICK;
            AtmosphereView.sampleAt(s.x,s.y,s.z,0,sample);
            gustMps=sample.gust;
            if(sample.nearestCoreBlocks<WeatherSampler.NO_CELL_BLOCKS&&sample.nearestCoreBlocks>0) {
                coreBlocks=sample.nearestCoreBlocks;
                coreBearing=sample.nearestCoreBearingDeg;
                coreIntensity=coreIntensity(now.cells(),sample.nearestCellId);
            }
            ring=gustRingAt(now,s.x,s.z);
        }
        boolean wet=s.underwater,under=s.underground&&!wet;
        boolean open=live&&s.skyOpen&&!under&&!wet;
        boolean roofed=live&&!s.skyOpen&&!under&&!wet;

        precipitation(s,live,open,roofed,rainI,hail);
        double roarTarget=live&&!under&&!wet?StormAudioLaws.roarGain(coreBlocks,coreIntensity,rainI)*(open?1:ROAR_INDOOR):0;
        gRoar=StormAudioLaws.slew(gRoar,roarTarget);
        double windTarget=live&&!under&&!wet?StormAudioLaws.windBedGain(speed,gustMps)*(open?1:INDOOR):0;
        gWind=StormAudioLaws.slew(gWind,windTarget);

        rain=loop(rain,s,"weather.rain.heavy",gRain,1,0,0,false);
        roof=loop(roof,s,"weather.rain.roof",gRoof,1,0,0,false);
        double[] toward=StormAudioLaws.bearing(coreBearing);
        roar=loop(roar,s,"weather.rain.roar",gRoar,1,toward[0]*ROAR_PLACE,toward[1]*ROAR_PLACE,true);
        wind=loop(wind,s,"weather.wind.bed",gWind,StormAudioLaws.windBedPitch(speed),0,0,false);
        patter=loop(patter,s,"weather.hail.patter",gPatter,1,0,0,false);

        double onset=live?gusts.update(s.time,ring,speed):0;
        if(!live)gusts.reset();
        if(onset>0&&!wet&&!under) {
            float volume=(float)(.8*onset*(open?1:INDOOR));
            s.level.playLocalSound(s.x,s.y,s.z,AtmosphereContent.sound("weather.wind.gust").value(),SoundSource.WEATHER,
                    volume,.9F+.2F*s.random.nextFloat(),false);
        }
    }

    /** WeatherSampler folds ring centres back onto the planet. Use the image nearest the listener. */
    static double gustRingAt(AtmosphereNow now,double x,double z) {
        var frame=now.frameB()!=null?now.frameB():now.frameA();
        double ring=0;
        for(CellView c:now.cells()) {
            if(!(c.ringStrength>0))continue;
            double rx=AtmosphereSkyMapping.nearest(c.ringX,x,frame,true);
            double rz=AtmosphereSkyMapping.nearest(c.ringZ,z,frame,false);
            ring=Math.max(ring,StormAudioLaws.ringStrengthAt(Math.hypot(x-rx,z-rz),
                    c.ringRadius,c.ringStrength,GustRing.FRONT_WIDTH));
        }
        return ring;
    }

    // Wind and the distant roar have their own sources. A local rain or hail loop
    // must not follow the player while the camera still samples the departure storm.
    void precipitation(Air.State s,boolean live,boolean open,boolean roofed,double rainI,double hail) {
        if(live&&!AtmosphereView.localPrecipitation(s)) {
            if(rain!=null)rain.stopNow();
            if(roof!=null)roof.stopNow();
            if(patter!=null)patter.stopNow();
            rain=roof=patter=null;
            gRain=gRoof=gPatter=0;
            return;
        }
        gRain=StormAudioLaws.slew(gRain,open?StormAudioLaws.rainBedGain(rainI):0);
        gRoof=StormAudioLaws.slew(gRoof,roofed?StormAudioLaws.roofBedGain(rainI):0);
        gPatter=StormAudioLaws.slew(gPatter,StormAudioLaws.hailPatterGain(hail,open));
    }

    private static AirLoopVoice loop(AirLoopVoice voice,Air.State s,String sound,double gain,double pitch,double dx,double dz,boolean unattenuated) {
        return AirLoopVoice.drive(voice,AtmosphereContent.sound(sound).value(),s,(float)gain,(float)pitch,
                StormAudioLaws.SLEW,unattenuated,dx,dz);
    }

    /** The rain intensity of the core of the cell with the sampler's nearest id: {@code 1 - exp(-coreRate / P0)}. */
    static double coreIntensity(List<CellView> cells,long nearestCellId) {
        if(nearestCellId==0)return 0;
        for(CellView c:cells) if(c.id==nearestCellId)return 1-Math.exp(-Math.max(0,c.coreRate)/WeatherSampler.P0);
        return 0;
    }
}
