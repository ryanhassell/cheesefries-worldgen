package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.*;
import org.realisticworldgen.planet.atmosphere.AtmosGrid;
import org.realisticworldgen.planet.season.SeasonCalendar;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.SurfaceWetnessLiveService.*;

class WetnessCalendarTests {
    private static final PlanetModel MODEL=new PlanetModel(847,
            new PlanetConfig(4096,32,8,.7,1,.45,63,PlanetConfig.Topology.BOUNDED,true));
    private static final SeasonCalendar PLAY=SeasonCalendar.identity().forPlay(0);
    private static final long DAY=Year.TICKS_A_DAY;

    private static RoutedSource source(PrecipitationRouter router,SeasonCalendar calendar) {
        return new RoutedSource(MODEL,AtmosGrid.of(MODEL.config),router,calendar);
    }

    @Test void countedDryFallbackUsesLocalWinterAndTheOriginalDayForSunAndWind() {
        for(int day:new int[]{125,269})for(boolean south:new boolean[]{false,true}) {
            int x=south?-1344:320,z=south?1216:-1216;
            int cell=MODEL.grid.cellAt(x,z);
            long from=day*DAY+18000,mid=from+INTERVAL_TICKS/2;
            var router=PrecipitationRouter.ledgerFromZero(1);
            router.fallbackToGap(from);
            var observed=source(router,PLAY).interval(cell,from,from+INTERVAL_TICKS);
            var expected=SurfaceMicroclimate.sampleAtSeason(MODEL,x,z,mid,0,PLAY.seasonTick(mid),0,0);
            assertEquals(south==(day==269),observed.temperatureC()<0);
            assertEquals(expected.surfaceCelsius(),observed.temperatureC());
            assertEquals(expected.windMetresPerSecond(),observed.windMetresPerSecond());
            assertEquals(expected.shortwaveWattsPerSquareMetre()/850,observed.solarFraction());
            assertEquals(0,observed.liquidMm());
            assertEquals(INTERVAL_TICKS,router.gapTicksCredited());
        }
    }

    @Test void delayedIntervalsUseTheirOwnSeasonAcrossARateChange() {
        long change=125*DAY+18000;
        var calendar=SeasonCalendar.identity().forPlay(change);
        var source=source(PrecipitationRouter.gapFromZero(1),calendar);
        int cell=MODEL.grid.cellAt(320,-1216);
        for(long from:new long[]{change-INTERVAL_TICKS,change+12*DAY}) {
            long mid=from+INTERVAL_TICKS/2;
            long date=mid<change?mid:change+(mid-change)/10;
            var expected=SurfaceMicroclimate.sampleAtSeason(MODEL,320,-1216,mid,0,date,0,0);
            assertEquals(expected.surfaceCelsius(),source.interval(cell,from,from+INTERVAL_TICKS).temperatureC());
        }
    }

    @Test void southernSummerEvaporationReachesThePlayerWetnessReadout() {
        long from=125*DAY+18000,to=from+INTERVAL_TICKS;
        long cell=MODEL.grid.cellAt(-320,832);
        var router=PrecipitationRouter.ledgerFromZero(1);
        router.fallbackToGap(from);
        router.resume(from,to);
        var data=new SurfaceWetnessSavedData();
        data.initialize("lake",Map.of(cell,new SurfaceWetnessSavedData.CellState(secondAtTick(from),5)));
        var step=advance(data,new Source("lake"),to,List.of(cell),source(router,PLAY));
        assertEquals(1,step.advancedIntervals());
        var wet=LocalWeatherPackets.observeWetness(data,cell,true,to,"lake");
        // One publication interval later, the remaining water no longer triggers dew here.
        assertEquals(2.0705,wet.storageMm(),.0001);
        long now=to+LocalWeatherPackets.SEND_TICKS;
        var clock=new WeatherClockService.Advance(now,now,now,0,1,new WeatherClock.Source(1,2,3,4),
                WeatherClock.Observation.UNCHANGED,List.of(),0);
        var dew=SurfaceDewEffects.condensation(MODEL,-320,832,clock,PLAY,0,0,wet);
        assertEquals(0,SurfaceDewEffects.visibleDewCount(dew.dewPotential(),0));
        assertTrue(LocalWeatherPackets.observeWetness(data,cell,false,to,"lake").source().isEmpty());
    }
}
