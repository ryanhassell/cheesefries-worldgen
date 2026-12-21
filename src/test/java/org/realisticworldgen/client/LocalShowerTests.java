package org.realisticworldgen.client;

import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.atmosphere.*;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LocalShowerTests {
    @AfterEach void clear() {
        AtmosphereView.publishForTest(AtmosphereNow.EMPTY);
    }

    private static Air.State dawn() {
        var s=new Air.State();
        s.sunY=.1;
        s.localWeather=s.skyOpen=true;
        s.rain=.9f;
        return s;
    }

    private static AtmosphereNow sample(float rain) {
        var point=AtmosphereNow.Player.CALM.toVector();
        point[0]=rain;
        var p=AtmosphereNow.Player.of(point);
        return new AtmosphereNow(true,1,1,1,1,0,1,1,false,null,null,0,0,p,p,List.of(),List.of());
    }

    @Test void departureShowerCannotSeedASkyBowAtTheDestination() {
        var s=dawn();
        AtmosphereView.publishForTest(sample(.9f));
        var sky=new Rainbows();
        sky.want(s);
        // Air runs at the new coordinates before the next camera publication.
        s.x=256;
        s.time++;
        sky.want(s);
        s.x=0; // the test publisher puts the new camera at the origin
        s.rain=0;
        AtmosphereView.publishForTest(sample(0));
        s.time++;
        assertEquals(0,sky.want(s));
    }

    @Test void localSprayStillBidsWithoutCameraWeather() throws ReflectiveOperationException {
        AtmosphereView.publishForTest(AtmosphereNow.EMPTY);
        var field=WaterfallSpray.class.getDeclaredField("plunges");
        field.setAccessible(true);
        var saved=field.get(null);
        try {
            var plunge=Class.forName(WaterfallSpray.class.getName()+"$Plunge").getDeclaredConstructors()[0];
            plunge.setAccessible(true);
            field.set(null,List.of(plunge.newInstance(0.,0.,0.,5,12,List.of(),List.of(),0)));
            assertEquals(Rainbows.RATE_SPRAY,new Rainbows().want(dawn()));
        } finally {
            field.set(null,saved);
        }
    }

    @Test void nearbyShowersAndVanillaRetainTheBow() {
        for(boolean planet:new boolean[]{false,true}) {
            var s=dawn();
            s.localWeather=planet;
            AtmosphereView.publishForTest(planet?sample(.9f):AtmosphereNow.EMPTY);
            var sky=new Rainbows();
            sky.want(s);
            s.x=planet?64:256;
            s.time++;
            s.rain=0;
            assertTrue(sky.want(s)>0);
        }
    }

    @Test void wrappedSeamAndDrySiteUseCoverageIndependentlyOfRain() {
        var grid=AtmosGrid.of(new PlanetConfig(16384,128,32,.70,1,.45,63,PlanetConfig.Topology.WRAPPED,true));
        var frame=FrameQuantizer.build(new AtmosState(0,1,grid.count()),new AtmosDiagnostics(grid.count()),
                grid,1,.25f,.5f,0);
        double edge=frame.globalCellsX()*frame.cellWidth()/2-1;
        var s=dawn();
        var camera=new CameraRain();
        camera.update(sample(0),null,null,edge,0,0,true);
        s.x=-edge;
        assertTrue(camera.localTo(s,frame));
        assertFalse(camera.visible(null));
        s.y=Double.NaN;
        assertFalse(camera.localTo(s,frame));
        s.y=65;
        assertFalse(camera.localTo(s,frame));
        s.y=0;
        camera.update(sample(.9f),null,null,s.x,0,0,false);
        assertFalse(camera.localTo(s,frame));
    }

    private static Field field(String name) throws ReflectiveOperationException {
        var f=StormAudio.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    @Test void localLoopsStopButWindAndRoarStayIndependent() throws ReflectiveOperationException {
        var s=dawn();
        var audio=new StormAudio();
        AtmosphereView.publishForTest(sample(0)); // hail alone can still sound
        audio.precipitation(s,true,true,false,0,20);
        assertEquals(StormAudioLaws.SLEW,field("gPatter").getDouble(audio));
        for(String name:List.of("rain","roof","patter","wind","roar")) {
            var event=SoundEvent.createVariableRangeEvent(Identifier.withDefaultNamespace("fixture"));
            var loop=new AirLoopVoice(event,RandomSource.create(10),1);
            field(name).set(audio,loop);
            s.x=256;
            audio.precipitation(s,true,true,false,1,20);
            boolean local=!name.equals("wind")&&!name.equals("roar");
            assertEquals(local,loop.isStopped());
            if(local)assertNull(field(name).get(audio));
            else assertSame(loop,field(name).get(audio));
        }
        assertEquals(0,field("gPatter").getDouble(audio));
        assertEquals(0,field("gRain").getDouble(audio));
        s.x=0;
        audio.precipitation(s,true,false,true,1,0);
        assertEquals(StormAudioLaws.SLEW,field("gRoof").getDouble(audio));
        audio.precipitation(s,true,true,false,1,0);
        assertEquals(0,field("gRoof").getDouble(audio));
        assertEquals(StormAudioLaws.SLEW,field("gRain").getDouble(audio));
    }
}
