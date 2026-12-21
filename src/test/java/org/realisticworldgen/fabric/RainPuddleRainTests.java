package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereService.Health;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import org.realisticworldgen.planet.atmosphere.AtmosDiagnostics;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.atmosphere.AtmosState;
import org.realisticworldgen.planet.atmosphere.FrameQuantizer;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;

import static org.junit.jupiter.api.Assertions.*;

class RainPuddleRainTests {
    private static RegionalWeatherService.Sample weather(double rain,double snow,double lightning,double freezing) {
        var local=new AtmosphereWeatherAdapter.Natural(rain,snow,lightning,0,0,0,freezing);
        return new RegionalWeatherService.Sample(rain,snow,lightning,0,0,
                AtmosphereWeatherAdapter.classify(local,0,null,0).event(),false);
    }

    private static AtmosphereService.AtmosphereSnapshot snapshot(Health health) {
        return new AtmosphereService.AtmosphereSnapshot(health,null,null,null,null,
                0,0,0,0,0,0,0,0,0,0,0,0,null,null,null);
    }

    @Test void hiddenDrizzleCannotSeedOrRefillPatches() {
        var live=snapshot(Health.RUNNING);
        for(double rain:new double[]{0,.10,.12,.13,.149,.15}) {
            var trace=weather(rain,0,0,0);
            assertFalse(RainPuddleService.forms(trace,true,true,true));
            assertFalse(RainPuddleService.liveRain(trace,live));
        }
        var shower=weather(.16,0,0,0);
        assertTrue(RainPuddleService.liveRain(shower,live));
        assertFalse(RainPuddleService.forms(shower,false,true,true));
        assertFalse(RainPuddleService.forms(shower,true,false,true));
        assertFalse(RainPuddleService.forms(shower,true,true,false));
        assertFalse(RainPuddleService.liveRain(weather(.13,0,Float.MIN_VALUE,0),live));
        assertTrue(RainPuddleService.liveRain(weather(.13,0,.2,0),live));
    }

    @Test void freezingRainNeedsVisibleLiquidAndCannotWinOverSnow() {
        var live=snapshot(Health.RUNNING);
        assertFalse(RainPuddleService.liveRain(weather(.045,0,0,.7),live));
        assertFalse(RainPuddleService.liveRain(weather(.05,0,0,.7),live));
        assertTrue(RainPuddleService.liveRain(weather(.08,0,0,.7),live));
        assertFalse(RainPuddleService.liveRain(weather(.25,.5,0,.7),live));
        assertFalse(RainPuddleService.liveRain(weather(.25,.5,0,0),live));
    }

    @Test void clearAndStaleReadingsLeaveExistingWaterToEvaporate() {
        var shower=weather(.4,0,0,0);
        assertFalse(RainPuddleService.liveRain(shower,null));
        for(var health:new Health[]{Health.FAILED,Health.PAUSED,Health.PAUSED_UNTIL_RESTART})
            assertFalse(RainPuddleService.liveRain(shower,snapshot(health)));
        var live=snapshot(Health.RUNNING);
        assertTrue(RainPuddleService.liveRain(shower,live));
        var trace=weather(.13,0,0,0);
        double refill=RainPuddleService.liveRain(trace,live)?trace.rain():0;
        double depth=RainPuddlePolicy.advance(RainPuddlePolicy.FORM_MM,20,0,.5,.5,refill,320);
        assertEquals(.888,depth,1e-9);
        assertTrue(RainPuddlePolicy.advance(depth,20,0,.5,.5,0,3200)<RainPuddlePolicy.GONE_MM);
        assertTrue(RainPuddlePolicy.advance(depth,20,0,.5,.5,shower.rain(),320)>depth);
    }

    private static WeatherFrame frame(int step,long source) {
        var grid=new AtmosGrid(1,8,512,1,4096,Topology.BOUNDED);
        return FrameQuantizer.build(new AtmosState(step,1,grid.count()),new AtmosDiagnostics(grid.count()),
                grid,source,.25f,.5f,0);
    }

    private static AtmosphereService.AtmosphereSnapshot published(Health health,WeatherFrame ahead) {
        return new AtmosphereService.AtmosphereSnapshot(health,"fixture",frame(2,847),frame(3,847),ahead,
                4,250,200,Long.MIN_VALUE,0,0,0,0,0,0,0,0,null,null,null);
    }

    @Test void skippedRainCannotFormOrRefillPuddlesDuringCatchUp() {
        var rain=weather(.56,0,0,0);
        for (var status:new Health[]{Health.RUNNING,Health.CATCHING_UP}) {
            var s=published(status,frame(4,847));
            // The level clock can jump before the worker sees its next target.
            var skip=new RainPuddleService.RainFrame(s,24251);
            assertTrue(skip.pair().held());
            assertFalse(skip.raining(rain));
            assertFalse(skip.raining(weather(.13,0,.4,0)));
            double refill=skip.raining(rain)?rain.rain():0;
            assertEquals(.888,RainPuddlePolicy.advance(1,20,0,.5,.5,refill,320),1e-9);
            for(int tick:new int[]{200,250,300,350,400})
                assertTrue(new RainPuddleService.RainFrame(s,tick).raining(rain));
            for(int tick:new int[]{199,401})
                assertFalse(new RainPuddleService.RainFrame(s,tick).raining(rain));
        }
    }

    @Test void onlyTheSelectedPairMaySupplyWater() {
        var rain=weather(.7,0,0,0);
        assertFalse(new RainPuddleService.RainFrame(null,250).raining(rain));
        assertFalse(new RainPuddleService.RainFrame(snapshot(Health.RUNNING),250).raining(rain));
        for(var ahead:new WeatherFrame[]{null,frame(4,848),frame(3,847)}) {
            var s=published(Health.RUNNING,ahead);
            assertTrue(new RainPuddleService.RainFrame(s,300).raining(rain));
            assertFalse(new RainPuddleService.RainFrame(s,301).raining(rain));
        }
        for(var status:new Health[]{Health.PAUSED,Health.PAUSED_UNTIL_RESTART,Health.FAILED})
            assertFalse(new RainPuddleService.RainFrame(published(status,frame(4,847)),350).raining(rain));
    }
}
