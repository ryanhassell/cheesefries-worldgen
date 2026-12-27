package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Year;
import org.realisticworldgen.planet.atmosphere.AtmosClimatology;
import org.realisticworldgen.planet.atmosphere.WeatherFrame;
import org.realisticworldgen.planet.atmosphere.WeatherSampler;
import org.realisticworldgen.planet.season.SeasonCalendar;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.WeatherClock.Observation.NORMAL;

class AtmosphereCalendarTests {
    private static final PlanetModel MODEL = new PlanetModel(847L,
            new PlanetConfig(8192, 64, 16, .70, 1, .45, 63, PlanetConfig.Topology.WRAPPED, true));

    private static AtmosphereService.Engine run(long tick, SeasonCalendar calendar, byte[] saved) {
        var first = new AtmosphereService.Input(tick, tick, NORMAL, 0, tick, false, 1, calendar);
        var engine = new AtmosphereService.Engine("calendar", MODEL, 847, 847, saved, first, 1);
        engine.setMotionScale(.33);
        engine.setNaturalGenesis(true);
        settle(engine);
        return engine;
    }

    private static void settle(AtmosphereService.Engine engine) {
        for (int i = 0; i < 12; i++) if (!engine.turn()) {
            assertEquals(AtmosphereService.Health.RUNNING, engine.snapshot().health());
            return;
        }
        fail("did not settle");
    }

    @Test void oldAndSpringStartTrackTheCalendarInBothHemispheresButKeepWeatherCadence() {
        for (long start : new long[]{12L, 22L}) {
            long anchor = start * Year.TICKS_A_DAY;
            long tick = anchor + Year.TICKS / 2 - 12_000;
            var calendar = SeasonCalendar.identity().forPlay(anchor);
            var e = run(tick, calendar, null);
            var w = e.snapshot();
            if (start == 12) {
                var raw = run(tick, SeasonCalendar.identity(), null).snapshot();
                // The same wet band at compass north is locally in winter, not summer.
                var old = WeatherSampler.sample(raw.frameA(), raw.frameB(), 2816, 82, -2816, 82, tick + 100, null);
                var now = WeatherSampler.sample(w.frameA(), w.frameB(), 2816, 82, -2816, 82, tick + 100, null);
                assertTrue(old.rainIntensity > .05 && old.snowIntensity == 0);
                assertTrue(now.snowIntensity > .05 && now.rainIntensity == 0);
            }
            var terrain = e.stepper().statics();
            assertNotEquals(Year.phase(tick), Year.phase(calendar.seasonTick(tick)));
            for (WeatherFrame frame : new WeatherFrame[]{w.frameA(), w.frameB(), w.frameAhead()}) {
                assertEquals(Year.phase(calendar.seasonTick(frame.tick())), frame.seasonPhase());
                assertEquals(Math.floorMod(frame.tick(), Year.TICKS_A_DAY) / (float) Year.TICKS_A_DAY, frame.sunFrac());
            }
            assertEquals(tick, w.frameA().tick());
            assertEquals(tick + 100, w.frameB().tick());
            assertEquals(tick + 200, w.frameAhead().tick());
            for (int i = 0; i < terrain.count(); i++) {
                double day = AtmosClimatology.tDay(terrain.tModel(i), terrain.latC(i), calendar.seasonTick(tick));
                for (WeatherFrame frame : new WeatherFrame[]{w.frameA(), w.frameB()})
                    assertEquals(Math.clamp(day, -64, 63.5), frame.value(i, WeatherFrame.Field.T_DAY), .25001);
            }
        }
    }

    @Test void lockedCalendarSurvivesReloadAndDoesNotFreezeSunOrForecast() {
        long tick = 28L * Year.TICKS_A_DAY;
        var calendar = SeasonCalendar.identity().withRate(12L * Year.TICKS_A_DAY, 0);
        var e = run(tick, calendar, null);
        e.requestSave();
        assertTrue(e.turn());
        var bytes = e.takePayload();
        assertNotNull(bytes);
        var loaded = run(tick + 300, SeasonCalendar.fromLongs(calendar.toLongs()), bytes);
        assertTrue(loaded.restoredFromPayload());
        for (var engine : new AtmosphereService.Engine[]{e, loaded}) {
            engine.offer(tick + 300, tick + 300, NORMAL, 300);
            settle(engine);
            var ahead = engine.snapshot().frameAhead();
            assertEquals(tick + 500, ahead.tick());
            assertEquals(Year.SUMMER, ahead.seasonPhase());
            assertEquals(500f / Year.TICKS_A_DAY, ahead.sunFrac());
        }
        assertArrayEquals(e.state().digest(), loaded.state().digest());
    }
}
