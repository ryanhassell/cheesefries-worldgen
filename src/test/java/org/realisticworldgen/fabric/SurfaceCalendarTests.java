package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SurfaceMicroclimate;
import org.realisticworldgen.planet.WeatherEventState;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.season.SeasonCalendar;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SurfaceCalendarTests {
    private static final PlanetModel MODEL=new PlanetModel(847L,
            new PlanetConfig(8192,64,16,.70,1,.45,63,PlanetConfig.Topology.WRAPPED,true));
    private static final int CELL=200;
    private static final long DAY=Year.TICKS_A_DAY,NOW=28*DAY;
    private static final SeasonCalendar SLOW=SeasonCalendar.identity().forPlay(12*DAY);

    @Test void migratedWinterDoesNotRetireGeneratedCoverDuringTheOldSummer() {
        var raw=SurfaceWeatherThawService.thermalHistory(MODEL,CELL,NOW,0,0,SeasonCalendar.identity());
        var winter=SurfaceWeatherThawService.thermalHistory(MODEL,CELL,NOW,0,0,SLOW);
        assertTrue(SurfaceWeatherThawService.settledGeneratedWarmth(NOW,raw.current(),raw.previous(),raw.before()));
        assertTrue(winter.current()<0&&winter.previous()<0&&winter.before()<0);
        assertFalse(SurfaceWeatherThawService.settledGeneratedWarmth(NOW,winter.current(),winter.previous(),winter.before()));
    }

    @Test void sampleEachCompletedDayAcrossALockAndKeepTodaysSunAndAnomalyLocal() {
        var calendar=SeasonCalendar.startingAt(-15*DAY).withRate(DAY+12_000,0);
        var h=SurfaceWeatherThawService.thermalHistory(MODEL,CELL,2*DAY,6_000,2,calendar);
        assertEquals(SurfaceWeatherThawService.siteCelsius(expected(2*DAY,6_000,calendar),2),h.current(),1e-10);
        assertEquals((expected(DAY+6_000,0,calendar)+expected(DAY+18_000,0,calendar))*.5,h.previous(),1e-10);
        assertEquals((expected(6_000,0,calendar)+expected(18_000,0,calendar))*.5,h.before(),1e-10);
        var early=SurfaceWeatherThawService.thermalHistory(MODEL,CELL,DAY,0,0,calendar);
        assertEquals(h.before(),early.previous());
        assertTrue(Double.isNaN(early.before()));
    }

    // Independent reference: keep the real weather day's energy balance and substitute only ambient air.
    private static double expected(long tick,long sun,SeasonCalendar calendar) {
        var raw=SurfaceMicroclimate.sampleWithSunOffset(MODEL,-3008,-3648,tick,sun,0,0);
        var air=SurfaceMicroclimate.sample(MODEL,-3008,-3648,calendar.seasonTick(tick),0,0).airCelsius();
        return raw.surfaceCelsius()-raw.airCelsius()+air;
    }

    @Test void shoreIceUsesActualWindAndTheLastTwoWeatherDaysInBothHemispheres() {
        var dates=SeasonCalendar.startingAt(22*DAY).forPlay(0);
        var cache=new SeasonalIceService.Slice();
        // Wrapped seed 847: northern pond fixture and a southern lake margin.
        long north=32*DAY+12_000;
        var freezing=cache.sample(MODEL,CELL,north,0,dates,()->0);
        assertEquals(expected(north,0,dates),freezing.current(),1e-10);
        assertTrue(WinterIce.starts(ThermometerReading.planetAirCelsius(freezing.current(),
                ThermometerReading.elevationAboveClimate(MODEL,CELL,88))));
        int lake=MODEL.grid.cellAt(-2880,2437);
        assertEquals(109,MODEL.column(-2880,2437).water());
        long now=134*DAY;
        var h=cache.sample(MODEL,lake,now,0,dates,()->0);
        double y=ThermometerReading.elevationAboveClimate(MODEL,lake,109);
        double current=ThermometerReading.planetAirCelsius(h.current(),y);
        double previous=ThermometerReading.planetAirCelsius(h.previous(),y);
        double before=ThermometerReading.planetAirCelsius(h.before(),y);
        assertTrue(current< -2&&previous> -2&&before< -2);
        boolean deep=SeasonalIceService.settledCold(now,current,previous,before);
        assertFalse(deep);
        var ice=new WinterIce(0,109,WinterIce.Stage.FREEZING,now-WinterIce.DEEP_FREEZE);
        assertSame(ice,ice.advance(now,current,deep));
        var warm=cache.sample(MODEL,lake,129*DAY+6_000,0,dates,()->0);
        var solid=new WinterIce(0,109,WinterIce.Stage.SOLID,0);
        assertEquals(WinterIce.Stage.SOFTENING,solid.advance(129*DAY+6_000,
                ThermometerReading.planetAirCelsius(warm.current(),y),false).stage());
    }

    @Test void iceCacheKeepsWeatherTimeAndInvalidatesHistoryOnCalendarReplacement() {
        long now=2*DAY;
        var dates=SeasonCalendar.fromLongs(SeasonCalendar.identity().forPlay(DAY+12_000).toLongs());
        var locked=SeasonCalendar.startingAt(dates.seasonTick(now)).withRate(0,0);
        var cache=new SeasonalIceService.Slice();
        var a=cache.sample(MODEL,CELL,now,6_000,dates,()->2);
        assertEquals(expected(now,6_000,dates)+2,a.current(),1e-10);
        assertEquals((expected(DAY+6_000,0,dates)+expected(DAY+18_000,0,dates))*.5,a.previous(),1e-10);
        assertSame(a,cache.sample(MODEL,CELL,now+180,6_000,dates,()->fail("unexpected resample")));
        var b=cache.sample(MODEL,CELL,now,6_000,locked,()->2);
        assertEquals(a.current(),b.current(),1e-10);
        assertNotEquals(a.previous(),b.previous());
        assertEquals((expected(DAY+6_000,0,locked)+expected(DAY+18_000,0,locked))*.5,b.previous(),1e-10);
        assertEquals(expected(now,0,locked),cache.sample(MODEL,CELL,now,0,locked,()->0).current(),1e-10);
    }

    @Test void wetBlockAndChunkSamplesStillNeedAnExposedFreezingEvent() {
        long now=NOW+6_000;
        for(double offset:new double[]{.5,8.5}) {
            double x=-3008+offset,z=-3648+offset;
            assertTrue(SurfaceMicroclimate.sample(MODEL,x,z,now,.8,.25).surfaceCelsius()>0);
            double cold=SurfaceMicroclimate.sampleAtSeason(MODEL,x,z,now,0,SLOW.seasonTick(now),.8,.25).surfaceCelsius();
            assertTrue(IceSheetPolicy.freezingRain(true,.8,cold,true));
            assertFalse(IceSheetPolicy.freezingRain(false,.8,cold,true));
            assertFalse(IceSheetPolicy.freezingRain(true,.8,cold,false));
            var event=new WeatherSurfaceCoatingPolicy.Conditions(WeatherEventState.Kind.FREEZING_RAIN,.8,cold,0,0,63);
            assertEquals(WeatherSurfaceCoatingData.Kind.GLAZE,WeatherSurfaceCoatingPolicy.classify(event));
        }
    }

    @Test void catchUpUsesWeatherDurationsWithoutReusingAnotherCalendarsWarmth() {
        long from=NOW+4_800,to=NOW+6_000;
        var warm=WeatherThawExposure.warmIntervals(MODEL,CELL,0,from,to);
        assertEquals(List.of(new WeatherThawExposure.WarmInterval(from,to)),warm);
        var winter=WeatherThawExposure.warmIntervals(MODEL,CELL,0,from,to,SLOW);
        assertTrue(winter.isEmpty());
        var entry=new IceSheetSavedData.Entry(0,4,Long.MAX_VALUE,-1,from);
        assertEquals(1,IceSheetPolicy.advanceWarmIntervals(entry,to,to,warm).layers());
        assertEquals(4,IceSheetPolicy.advanceWarmIntervals(entry,to,to,winter).layers());
        assertEquals(warm,WeatherThawExposure.warmIntervals(MODEL,CELL,0,from,to));

        var empty=WeatherSurfaceCoatingPolicy.VerifiedExposure.none(WeatherSurfaceCoatingData.Kind.GLAZE);
        var unknown=new WeatherSurfaceCoatingPolicy.VerifiedInterval(false,empty,0);
        var observed=new WeatherSurfaceCoatingPolicy.VerifiedInterval(true,empty,123);
        var steps=List.of(new WeatherSurfaceCoatingHistorySavedData.Step(to,unknown,false),
                new WeatherSurfaceCoatingHistorySavedData.Step(to+123,observed,true));
        var source=new WeatherSurfaceCoatingHistorySavedData.Historical(steps,to+123,true);
        var replay=WeatherSurfaceCoatingService.modeledThaw(source,MODEL,CELL,0,from,SLOW);
        assertEquals(0,replay.steps().getFirst().interval().continuousWarmTicks());
        assertEquals(observed,replay.steps().getLast().interval());
    }
}
