package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SeasonalTemperature;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.season.SeasonCalendar;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.WinterIce.Stage.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WinterIceReplayTests {
    private final PlanetModel model=new PlanetModel(46,new PlanetConfig(16384,64,16,.5,1,.45,63,PlanetConfig.Topology.BOUNDED,true));

    @Test void firstLoadAndMaintenanceDuringCatchUpCannotMeltASkippedAfternoon() {
        int x=-4864,z=3649,y=76,cell=model.grid.cellAt(x,z);
        assertEquals(y,model.column(x,z).water());
        double lapse=ThermometerReading.elevationAboveClimate(model,cell,y)
                *PlanetModel.LAPSE_PER_METRE*SeasonalTemperature.CELSIUS_PER_MODEL_UNIT;
        var climate=new SeasonalIceService.Slice();
        var dates=SeasonCalendar.identity().forPlay(0);
        var policy=WeatherClockService.POLICY;
        var source=new WeatherClock.Source(1,2,46,100);
        long start=244L*Year.TICKS_A_DAY+18000;
        var state=new WeatherClock.State(policy.id(),source,start,100,start,start,0);
        var saved=new WinterIce((z&15)*16+(x&15),y,FREEZING,start-200);
        assertTrue(WinterIce.starts(climate.sample(model,cell,saved.since(),0,dates,()->0).current()-lapse));
        WinterIce early=saved;
        for(int i=1;i<=24;i++) {
            long before=state.processedWeatherTick();
            var result=WeatherClock.advance(policy,source,state,start+Year.TICKS_A_DAY+i-1,100+i);
            state=result.state();
            if(i!=8&&i!=9&&state.pendingTicks()!=0)continue;
            var clock=new WeatherClockService.Advance(before,state.processedWeatherTick(),state.targetWeatherTick(),
                    state.pendingTicks(),policy.id(),source,result.observation(),List.of(),WeatherClock.sunOffsetTicks(state));
            long now=clock.canonicalProcessedTick();
            double temperature=climate.sample(model,cell,now,clock.sunOffsetTicks(),dates,()->0).current()-lapse;
            // A saved seasonal_ice block has no WinterIce record. Its load sweep samples
            // the exact tick and its random tick uses the same slice as attached ice.
            double sweep=SurfaceWeatherThawService.thermalHistory(model,cell,now,clock.sunOffsetTicks(),0,dates)
                    .current()-lapse;
            if(SeasonalIceService.reviewDue(List.of(early),clock))early=early.advance(now,temperature,false);
            if(state.pendingTicks()!=0) {
                assertTrue(temperature>0&&sweep>0);
                assertFalse(SeasonalIceService.iceClockReady(clock));
                assertSame(saved,early);
            } else {
                assertTrue(SeasonalIceService.iceClockReady(clock));
                assertTrue(WinterIce.starts(sweep));
                assertTrue(WinterIce.starts(temperature));
                assertEquals(SOLID,early.stage());
                assertEquals(saved.advance(now,temperature,false),early);
                return;
            }
        }
        fail("The weather clock did not settle");
    }

    @Test void aSkippedNightCannotFreezeOpenWaterBetweenWarmAfternoons() {
        int x=-4864,z=3649,y=76,cell=model.grid.cellAt(x,z);
        assertEquals(y,model.column(x,z).water());
        double lapse=ThermometerReading.elevationAboveClimate(model,cell,y)
                *PlanetModel.LAPSE_PER_METRE*SeasonalTemperature.CELSIUS_PER_MODEL_UNIT;
        var climate=new SeasonalIceService.Slice();
        var dates=SeasonCalendar.identity().forPlay(0);
        var policy=WeatherClockService.POLICY;
        var source=new WeatherClock.Source(1,2,46,100);
        long start=244L*Year.TICKS_A_DAY+6000;
        var state=new WeatherClock.State(policy.id(),source,start,100,start,start,0);
        assertTrue(climate.sample(model,cell,start,0,dates,()->0).current()-lapse>0);
        boolean crossedCold=false;
        for(int i=1;i<=24;i++) {
            long before=state.processedWeatherTick();
            var result=WeatherClock.advance(policy,source,state,start+Year.TICKS_A_DAY+i-1,100+i);
            state=result.state();
            var clock=new WeatherClockService.Advance(before,state.processedWeatherTick(),state.targetWeatherTick(),
                    state.pendingTicks(),policy.id(),source,result.observation(),result.windows(),WeatherClock.sunOffsetTicks(state));
            double temperature=climate.sample(model,cell,clock.canonicalProcessedTick(),clock.sunOffsetTicks(),dates,()->0)
                    .current()-lapse;
            assertFalse(SeasonalIceService.canStart(clock,temperature));
            if(clock.pendingTicks()==0) {
                assertTrue(crossedCold);
                assertTrue(temperature>0);
                assertTrue(SeasonalIceService.canStart(clock,-1));
                assertFalse(SeasonalIceService.canStart(clock,-.99));
                return;
            }
            crossedCold|=WinterIce.starts(temperature);
        }
        fail("The weather clock did not settle");
    }
}
