package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereService.Health;
import org.realisticworldgen.fabric.RainPuddleService.RainFrame;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.WeatherEventState;
import org.realisticworldgen.planet.atmosphere.AtmosDiagnostics;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;

import static org.junit.jupiter.api.Assertions.*;

class IceGrowthFrameTests {
    private static final long NOW=10009;

    private static WeatherFrame frame(int step,boolean liquid) {
        var grid=new AtmosGrid(1,8,512,1,4096,Topology.BOUNDED);
        var state=new AtmosState(step,100,grid.count());
        var d=new AtmosDiagnostics(grid.count());
        for(int i=0;i<grid.count();i++) {
            state.ts[i]=liquid?-1:-6;
            state.ta[i]=liquid?3:-12;
            d.tDay[i]=state.ts[i];
            d.hMeanY[i]=63;
            d.rh[i]=.95f;
            d.lcl[i]=70;
            d.precip[i]=.03f;
            d.windX[i]=liquid?0:21;
            d.freezing[i]=liquid;
            d.rainFrac[i]=liquid?1:0;
        }
        return FrameQuantizer.build(state,d,grid,847,.25f,.5f,0);
    }

    private static AtmosphereService.AtmosphereSnapshot published(boolean liquid,Health health) {
        return new AtmosphereService.AtmosphereSnapshot(health,"fixture",frame(2,liquid),frame(3,liquid),
                frame(4,liquid),4,250,200,health==Health.RUNNING?Long.MIN_VALUE:NOW-29,
                0,0,0,0,0,0,0,0,null,null,null);
    }

    private static RegionalWeatherService.Sample sample(RainFrame frame) {
        var s=frame.pair().sample(256,64,256,63,null);
        var n=AtmosphereWeatherAdapter.naturalOf(s,frame.snapshot(),NOW);
        var event=AtmosphereWeatherAdapter.classify(n,0,null,NOW).event();
        return new RegionalWeatherService.Sample(n.rain(),n.snow(),n.convective(),n.windX(),n.windZ(),event,false);
    }

    @Test void aHeldStormCannotPayAnExistingSheetsGrowthDeadline() {
        for(boolean liquid:new boolean[]{true,false}) {
            var snapshot=published(liquid,Health.RUNNING);
            for(int target:new int[]{200,250,300,350,400,401,24251,199}) {
                var frame=new RainFrame(snapshot,target);
                var sample=sample(frame);
                assertEquals(liquid?WeatherEventState.Kind.FREEZING_RAIN:WeatherEventState.Kind.BLIZZARD,
                        sample.event().kind());
                boolean live=target>=200&&target<=400;
                assertEquals(!live,frame.pair().held());
                assertEquals(live&&liquid,frame.wet(sample,true));
                double intensity=sample.event().intensity();
                boolean freezing=IceSheetPolicy.freezingRain(frame.icingEvent(sample),intensity,-4,true);
                var entry=new IceSheetSavedData.Entry(9,2,NOW,-1,NOW-20);
                var step=IceSheetPolicy.advance(entry,NOW,freezing,-4,IceSheetPolicy.growthTicks(intensity));
                assertEquals(live?3:2,step.layers(),"target "+target);
                assertFalse(IceSheetPolicy.freezingRain(frame.icingEvent(sample),intensity,-4,false));
                if(!live) {
                    assertEquals(Long.MAX_VALUE,step.nextGrowthTick());
                    var stopped=new IceSheetSavedData.Entry(9,2,step.nextGrowthTick(),-1,NOW);
                    var resumed=IceSheetPolicy.advance(stopped,NOW+20,true,-4,IceSheetPolicy.growthTicks(intensity));
                    assertEquals(2,resumed.layers());
                    assertTrue(resumed.nextGrowthTick()>NOW+20&&resumed.nextGrowthTick()<Long.MAX_VALUE);
                }
            }
        }
    }

    @Test void aHeldStormCannotLeaveFaceCoatingsForANewChunkToReplay() {
        for(boolean liquid:new boolean[]{true,false}) {
            var kind=liquid?WeatherSurfaceCoatingData.Kind.GLAZE:WeatherSurfaceCoatingData.Kind.FROST;
            var snapshot=published(liquid,Health.RUNNING);
            for(int target:new int[]{199,200,250,300,350,400,401,24251}) {
                var frame=new RainFrame(snapshot,target);
                var raw=sample(frame);
                boolean live=target>=200&&target<=400;
                var reading=WeatherSurfaceCoatingService.forDeposition(frame,raw);
                if(live)assertSame(raw,reading);
                var conditions=new WeatherSurfaceCoatingPolicy.Conditions(reading.event().kind(),
                        reading.event().intensity(),-5,reading.windXMps(),reading.windZMps(),0x3f);
                assertEquals(live?kind:null,WeatherSurfaceCoatingPolicy.classify(conditions));
                var history=new WeatherSurfaceCoatingHistorySavedData();
                var source=new org.realisticworldgen.planet.WeatherClock.Source(1,2,847,1);
                history.recordNatural(source,7,target-10,target,conditions);
                var later=history.retained(source,7,264.5,264.5,target+20,0x3f,kind,-5);
                assertEquals(live,WeatherSurfaceCoatingService.firstDepositionWindow(later,0)!=null);
            }
        }
    }

    @Test void theFadingReadingIsNotNewWater() {
        for(var health:new Health[]{Health.CATCHING_UP,Health.PAUSED,Health.FAILED}) {
            var frame=new RainFrame(published(false,health),250);
            var sample=sample(frame);
            assertEquals(WeatherEventState.Kind.BLIZZARD,sample.event().kind());
            assertFalse(frame.icingEvent(sample));
            assertEquals(WeatherEventState.Kind.CLEAR,WeatherSurfaceCoatingService.forDeposition(frame,sample).event().kind());
        }
    }
}
