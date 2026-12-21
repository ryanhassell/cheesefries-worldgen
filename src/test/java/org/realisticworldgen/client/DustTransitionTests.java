package org.realisticworldgen.client;

import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.LocalWeatherPackets;
import org.realisticworldgen.fabric.WeatherEventPackets;
import org.realisticworldgen.planet.WeatherEventState;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.WeatherEventState.Kind.*;

class DustTransitionTests {
    private static final WeatherEventState SAND=new WeatherEventState(SANDSTORM,1,0,false,25);
    private static final WeatherEventState SNOWSTORM=new WeatherEventState(BLIZZARD,1,0,false,25);

    private static Air.State plain() {
        AirSky.forget();
        var air=new Air.State();
        air.localWeather=air.skyOpen=true;
        air.windX=1.2;
        air.y=66;
        SandLook.set(new SandLook.Wall(-1,0,0,0,1,0,64,1,1,1,1),0);
        for(int i=0;i<90;i++) AirSky.tickLocalEventFog(air,SAND);
        assertEquals(1,AirSky.eventDust());
        assertEquals(1,StormRoar.localDust(air,SAND));
        return air;
    }

    @Test void localSnowBeatsBothALateSandPacketAndAPersistingFront() {
        try {
            var state=plain();
            var packet=new WeatherEventPackets.State("test:ridge",300,SAND,false);
            int ttl=LocalWeatherPackets.SEND_TICKS*3;
            state.y=245;
            state.snow=.6F;
            for(int age:new int[]{0,ttl,ttl+1}) {
                var event=LocalWeatherView.freshEvent(packet,1000,"test:ridge",1000+age);
                assertEquals(age<=ttl,event!=null);
                AirSky.tickLocalEventFog(state,event);
                assertEquals(0,AirSky.eventDust());
                assertEquals(.85,AtmosphereSkyMapping.dryLevel(.85,AirSky.eventDust()));
                assertEquals(0,StormRoar.localDust(state,event));
                assertEquals(0,StormRoarAudio.grainChance(StormRoar.localDust(state,event),2.5));
            }
            state.snow=0;
            AirSky.tickLocalEventFog(state,SAND);
            assertEquals(AirSky.EASE,AirSky.eventDust());
        } finally {AirSky.forget();}
    }

    @Test void snowEventArrivingBeforeTheLocalSampleRetainsSnowAudio() {
        try {
            var state=plain();
            AirSky.tickLocalEventFog(state,SNOWSTORM);
            assertEquals(0,AirSky.eventDust());
            assertEquals(0,StormRoar.localDust(state,SNOWSTORM));
            assertEquals(1,StormRoar.snowStrength(SNOWSTORM,false));
        } finally {AirSky.forget();}
    }

    @Test void distanceAndWindAloneDoNotCancelTheNormalFade() {
        try {
            var state=plain();
            state.y=250;
            state.windX=-1.2;
            var wind=new WeatherEventState(WIND,1,0,false,25);
            assertEquals(1,StormRoar.localDust(state,wind));
            SandLook.set(new SandLook.Wall(200,0,200,0,-1,0,249,1,1,1,1),200);
            assertFalse(DustTransition.blocked(state,wind));
            AirSky.tickLocalEventFog(state,wind);
            assertEquals(1-AirSky.EASE,AirSky.eventDust(),1e-8);
        } finally {AirSky.forget();}
    }

    @Test void cancellingAnExistingLoopStopsItBeforeAnotherMixerTick() {
        var sound=SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("realistic_worldgen","weather.sandstorm.roar"));
        var loop=new AirLoopVoice(sound,RandomSource.create(123),.7F);
        loop.want(0,64,0,.3F,.7F);
        assertFalse(loop.isStopped());
        loop.stopNow();
        assertTrue(loop.isStopped());
    }
}
