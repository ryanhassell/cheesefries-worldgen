package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SeasonalTemperature;
import org.realisticworldgen.planet.SurfaceMicroclimate;
import org.realisticworldgen.planet.WeatherEventState;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.season.SeasonCalendar;
import org.realisticworldgen.planet.season.SeasonHemisphere;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.SurfaceSnowProjectionService.*;

class SnowProjectionCalendarTests {
    private static final PlanetModel MODEL=new PlanetModel(847,
            new PlanetConfig(4096,32,8,.7,1,.45,63,PlanetConfig.Topology.BOUNDED,true));
    private static final SeasonCalendar PLAY=SeasonCalendar.identity().forPlay(0);
    private static final long DAY=Year.TICKS_A_DAY;

    // Retain the surface energy balance of the weather day and replace just the annual air component.
    private static double expected(double x,double z,long tick,long sun,SeasonCalendar calendar,double intensity) {
        var raw=SurfaceMicroclimate.sampleWithSunOffset(MODEL,x,z,tick,sun,intensity,0);
        double air=SurfaceMicroclimate.sample(MODEL,x,z,calendar.seasonTick(tick),intensity,0).airCelsius();
        return raw.surfaceCelsius()-raw.airCelsius()+air;
    }

    @Test void powderFollowsLocalWinterAtOppositeLatitudes() {
        var storm=new WeatherEventState(WeatherEventState.Kind.BLIZZARD,.85,0,false,21);
        for(boolean south:new boolean[]{true,false}) {
            int x=south?-1344:320,z=south?1216:-1216;
            int cell=MODEL.grid.cellAt(x,z),y=MODEL.column(x,z).top()+1;
            double lat=MODEL.grid.latitude(cell);
            assertEquals(south?.59375:-.59375,lat);
            assertEquals(south,SeasonHemisphere.compassSide(MODEL.config.topology(),lat)==SeasonHemisphere.Side.SOUTH);
            double lapse=ThermometerReading.elevationAboveClimate(MODEL,cell,y)*PlanetModel.LAPSE_PER_METRE
                    *SeasonalTemperature.CELSIUS_PER_MODEL_UNIT;
            for(int day:new int[]{125,269}) {
                long now=day*DAY+18000;
                boolean winter=south==(day==269);
                assertEquals(winter?SeasonCalendar.Season.WINTER:SeasonCalendar.Season.SUMMER,
                        SeasonCalendar.Season.ofPhase(PLAY.localPhaseExact(now,lat)));
                double skin=projectionCelsius(MODEL,x+.5,z+.5,now,0,PLAY,storm.intensity());
                double temp=powderCelsius(skin,0,lapse);
                assertEquals(winter,PowderSnowStormPolicy.suitable(storm,temp));
                assertEquals(expected(x+.5,z+.5,now,0,PLAY,storm.intensity()),skin,1e-9);
                assertFalse(PowderSnowStormPolicy.suitable(WeatherEventState.clear(0),temp));
            }
        }
    }

    @Test void openSliceMapsEachQuarterAcrossALockButKeepsElapsedWeatherTime() {
        long from=125*DAY+18000,to=from+1000;
        var locked=PLAY.withRate(from+400,0);
        double a=expected(-1344,1216,from+250,0,locked,.6);
        double b=expected(-1344,1216,from+750,0,locked,.6);
        assertEquals((a+b)*.5,openCelsius(MODEL,-1344,1216,locked,from,to,6),1e-9);
        assertEquals((SurfaceMicroclimate.sample(MODEL,-1344,1216,from+250,.6,0).surfaceCelsius()
                +SurfaceMicroclimate.sample(MODEL,-1344,1216,from+750,.6,0).surfaceCelsius())*.5,
                openCelsius(MODEL,-1344,1216,SeasonCalendar.identity(),from,to,6));
    }

    @Test void unchangedCalendarIsExactAndALockedSeasonDoesNotFreezeSunOrWind() {
        var locked=SeasonCalendar.startingAt(-4*DAY).withRate(0,0);
        long now=125*DAY+18000;
        for(long sun:new long[]{0,12000}) {
            double raw=SurfaceMicroclimate.sampleWithSunOffset(MODEL,320.5,-1215.5,now,sun,.85,0).surfaceCelsius();
            assertEquals(raw,projectionCelsius(MODEL,320.5,-1215.5,now,sun,SeasonCalendar.identity(),.85));
            assertEquals(expected(320.5,-1215.5,now,sun,locked,.85),
                    projectionCelsius(MODEL,320.5,-1215.5,now,sun,locked,.85),1e-9);
        }
    }
}
