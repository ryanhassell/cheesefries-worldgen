package org.realisticworldgen.fabric;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SurfaceCondensation;
import org.realisticworldgen.planet.SurfaceFrostLifecycle;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.season.SeasonCalendar;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.SurfaceFrostLifecycle.Action.*;

class SeasonalFrostClockTests {
    private static final long NIGHT=1_050_017;
    private static final PlanetModel MODEL=new PlanetModel(847,
            new PlanetConfig(8192,128,32,.70,1,.45,63,PlanetConfig.Topology.BOUNDED,true));

    private static WeatherClockService.Advance clock(long offset) {
        return new WeatherClockService.Advance(NIGHT,NIGHT,NIGHT,0,1,new WeatherClock.Source(1,2,3,4),
                WeatherClock.Observation.UNCHANGED,List.of(),offset);
    }

    @Test void coldAndWarmNightsFollowTheSavedSeasonAtBothEndsOfTheFrostLifecycle() {
        var calendar=SeasonCalendar.identity().forPlay(528_000);
        var empty=new LocalWeatherPackets.Wetness("",-1,0,0,0,0,0);
        for(boolean cold:new boolean[]{false,true}) {
            double x=cold?-3103.5:3296.5,z=cold?2848.5:-2783.5;
            double frost=SurfaceDewEffects.condensation(MODEL,x,z,clock(0),calendar,0,0,empty).frostPotential();
            assertEquals(cold,SurfaceFrostLifecycle.mayPlace(true,true,true,frost));
            assertEquals(0,SurfaceDewEffects.visibleFrostPotential(frost,.04));
            // A random tick on the nearby seeded target has no packet or wetness observation.
            double existing=SurfaceDewEffects.condensation(MODEL,x+6,z+6,clock(0),calendar,0,0,null).frostPotential();
            assertEquals(cold?KEEP:MELT,SurfaceFrostLifecycle.decide(true,existing));
        }
    }

    @Test void identityKeepsBothWaterPathsAndAShiftedSunStillStopsCondensation() {
        double x=3296.5,z=-2783.5;
        var water=new LocalWeatherPackets.Wetness("test",1,0,3,4,1,2);
        for(long offset:new long[]{0,12000}) {
            var clock=clock(offset);
            var identity=SeasonCalendar.identity();
            assertEquals(SurfaceCondensation.sampleWithSunOffset(MODEL,x,z,NIGHT,offset,0,0),
                    SurfaceDewEffects.condensation(MODEL,x,z,clock,identity,0,0,null));
            assertEquals(SurfaceCondensation.sampleWithSunOffset(MODEL,x,z,NIGHT,offset,.02,.1,.75),
                    SurfaceDewEffects.condensation(MODEL,x,z,clock,identity,.02,.1,water));
        }
        var slow=SeasonCalendar.identity().forPlay(528_000);
        assertTrue(SurfaceDewEffects.condensation(MODEL,x,z,clock(0),slow,0,0,water).dewPotential()>.6);
        assertEquals(0,SurfaceDewEffects.condensation(MODEL,x,z,clock(12000),slow,0,0,water).condensationPotential());
    }
}
