package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereService.Health;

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
}
