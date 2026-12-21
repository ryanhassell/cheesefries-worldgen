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

    @Test void onlyHeavyLocalLiquidRainFormsOrSustainsWater() {
        var frame=new RainPuddleService.RainFrame(published(Health.RUNNING,null),250);
        for(double rain:new double[]{0,.08,.13,.16,.4,.56,.7,Math.nextDown(.8),1.01}) {
            for(var sample:new RegionalWeatherService.Sample[]{weather(rain,0,0,0),weather(rain,0,.5,0),weather(rain,0,0,.7)}) {
                assertFalse(RainPuddleService.forms(sample,true,true,true));
                assertFalse(frame.wet(sample,true));
            }
        }
        assertFalse(frame.wet(null,true));
        for(double rain:new double[]{.8,.99,1}) {
            var storm=weather(rain,0,0,0);
            assertTrue(frame.wet(storm,true));
            assertTrue(frame.wet(weather(rain,0,.5,.7),true));
            assertFalse(frame.wet(storm,false));
            assertFalse(frame.wet(weather(rain,rain,0,0),true));
            assertFalse(frame.wet(weather(rain,1,0,.7),true));
            assertFalse(RainPuddleService.forms(storm,false,true,true));
            assertFalse(RainPuddleService.forms(storm,true,false,true));
            assertFalse(RainPuddleService.forms(storm,true,true,false));
        }
        for(double bad:new double[]{Double.NaN,Double.POSITIVE_INFINITY,-.1})
            assertFalse(RainPuddlePolicy.forms(.9,bad,true,true,true));
    }

    @Test void oldWaterLosesEligibilityEvenBeforeItsDryDeadline() {
        var heavy=weather(.9,0,0,0);
        var owner=new RainPuddleSavedData.Entry(7,8,9);
        for(var status:Health.values()) {
            var frame=new RainPuddleService.RainFrame(published(status,null),250);
            assertEquals(status==Health.RUNNING?8:0,frame.retainedDepth(owner,329,heavy,true));
            assertEquals(0,frame.retainedDepth(owner,329,heavy,false));
            assertEquals(0,frame.retainedDepth(owner,329,weather(0,0,0,0),true));
            assertEquals(0,frame.retainedDepth(owner,329,weather(.79,0,.5,0),true));
            assertEquals(0,frame.retainedDepth(owner,9+RainPuddlePolicy.STALE_TICKS,heavy,true));
        }
        var mixed=new AtmosphereWeatherAdapter.FramePair(frame(2,847),frame(3,848),250,false);
        assertFalse(new RainPuddleService.RainFrame(published(Health.RUNNING,null),mixed).wet(heavy,true));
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
        var rain=weather(.96,0,0,0);
        for (var status:new Health[]{Health.RUNNING,Health.CATCHING_UP}) {
            var s=published(status,frame(4,847));
            // The level clock can jump before the worker sees its next target.
            var skip=new RainPuddleService.RainFrame(s,24251);
            assertTrue(skip.pair().held());
            assertFalse(skip.raining(rain));
            assertFalse(skip.raining(weather(.13,0,.4,0)));
            for(int tick:new int[]{200,250,300,350,400})
                assertEquals(status==Health.RUNNING,new RainPuddleService.RainFrame(s,tick).raining(rain));
            for(int tick:new int[]{199,401})
                assertFalse(new RainPuddleService.RainFrame(s,tick).raining(rain));
        }
    }

    @Test void onlyTheSelectedPairMaySupplyWater() {
        var rain=weather(.9,0,0,0);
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
