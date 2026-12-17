package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.atmosphere.VortexView;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.VortexRec.*;

class VortexAudioLawsTests {
    private final VortexAudioLaws mix=new VortexAudioLaws();

    private static VortexView at(int kind,int x) {
        var v=new VortexView();
        v.kind=(byte)kind;
        v.vmax=60;
        v.x=v.cx=x;
        v.radius=1000;
        v.r17=8000;
        return v;
    }

    private void play(VortexView... views) {
        mix.mix(List.of(views),0,0,0,0,55,1,true,false,false);
    }

    @Test void differentFunnelVoices() {
        play(at(KIND_TORNADO,0));
        assertEquals(.9,mix.roar,1e-6);
        assertEquals(.85+.15*60/95,mix.pitch,1e-6);
        assertEquals(0,mix.dx);
        assertTrue(mix.debris>0);
        play(at(KIND_LANDSPOUT,0));
        assertEquals(.54,mix.roar,1e-6);
        play(at(KIND_WATERSPOUT,0));
        assertEquals(.36,mix.roar,1e-6);
        assertEquals(1.3,mix.pitch);
        assertEquals(0,mix.debris);
    }

    @Test void limitRangeAndGain() {
        play(at(KIND_TORNADO,3000),at(KIND_WATERSPOUT,600),at(KIND_LANDSPOUT,3500));
        assertEquals(0,mix.roar);
        play(at(KIND_BAND_TORNADO,1500));
        assertEquals(.9*Math.pow(.5,1.6),mix.roar,1e-6);
        assertEquals(0,mix.debris);
        assertEquals(1,VortexAudioLaws.roarGain(KIND_TORNADO,0,105));
    }

    @Test void windOnlyHowlsInsideStorm() {
        play(at(KIND_TORNADO,70),at(KIND_CYCLONE,21000));
        assertEquals(0,mix.howl);
        play(at(KIND_CYCLONE,1000));
        assertEquals(.8,mix.howl,1e-6);
        assertEquals(0,mix.roar);
        assertEquals(0,VortexAudioLaws.howlGain(25));
        assertEquals(.4,VortexAudioLaws.howlGain(40),1e-6);
    }

    @Test void shelterAndLossOfWeather() {
        var v=List.of(at(KIND_TORNADO,0),at(KIND_CYCLONE,1000));
        mix.mix(v,0,0,0,0,55,1,false,false,false);
        assertEquals(.45,mix.roar,1e-6);
        assertEquals(.4,mix.howl,1e-6);
        for(int i=0;i<3;i++) {
            mix.mix(v,0,0,0,0,55,i==0?0:1,true,i==1,i==2);
            assertEquals(0,mix.howl+mix.roar+mix.debris);
        }
        play();
        assertEquals(0,mix.howl+mix.roar+mix.debris);
    }

    @Test void wrappedDirectionAndPresence() {
        var v=at(KIND_TORNADO,9950);
        v.presence=.5F;
        v.funnelAlpha=.25F;
        mix.mix(List.of(v),0,0,10000,10000,0,1,true,false,false);
        assertEquals(-16,mix.dx,1e-6);
        assertEquals(0,mix.dz);
        assertEquals(.125*VortexAudioLaws.roarGain(KIND_TORNADO,50,60),mix.roar,1e-6);
    }

    @Test void strongestWinsAndDebrisStaysNear() {
        var one=at(KIND_TORNADO,150);
        play(one);
        double gain=mix.roar;
        play(at(KIND_WATERSPOUT,-20),one,at(KIND_TORNADO,-200));
        assertEquals(gain,mix.roar);
        assertEquals(16,mix.dx,1e-6);
        assertEquals(0,mix.debris);
    }

    @Test void loopTickRisesAndFallsAtMostTwoPercent() {
        double gain=0;
        for(int i=1;i<=25;i++) {
            gain=WindAudio.ease(gain,.9,StormAudioLaws.SLEW);
            assertEquals(.02*i,gain,1e-6);
        }
        for(int i=24;i>=0;i--) {
            gain=WindAudio.ease(gain,0,StormAudioLaws.SLEW);
            assertEquals(.02*i,gain,1e-6);
        }
    }
}
