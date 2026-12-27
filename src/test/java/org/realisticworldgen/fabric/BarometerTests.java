package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.StormWarningPolicy;
import org.realisticworldgen.planet.atmosphere.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereService.Health;
import static org.realisticworldgen.fabric.BarometerReading.Trend;

class BarometerTests {
    private static WeatherFrame frame(int step, float anomaly, long source) {
        var grid = new AtmosGrid(1, 1, 512, 8, 512, PlanetConfig.Topology.BOUNDED);
        var diagnostics = new AtmosDiagnostics(1);
        diagnostics.pPrime[0] = anomaly;
        return FrameQuantizer.build(new AtmosState(step, 100, 1), diagnostics, grid, source, 0, 0, 0);
    }

    private static AtmosphereService.AtmosphereSnapshot series(Health health, long source, float a, float b, float c) {
        return new AtmosphereService.AtmosphereSnapshot(health, "", frame(0, a, source), frame(1, b, source),
                frame(2, c, source), 2, 50, 0, Long.MIN_VALUE, 2, 0, 0, 0, 0, 0, 0, 0, null, null, null);
    }

    private static WeatherSample sample(AtmosphereWeatherAdapter.FramePair pair) {
        return pair.sample(8, 65, 8, 64, null);
    }

    @Test void aQuietRepeatStillGivesTheNewRangeButNeverReplaysTheChime() throws IOException {
        var live = series(Health.RUNNING, 1, 4, -4, 4);
        var watch = new StormWarningService.Watch();
        var first = StormWarningPolicy.assess(StormWarningPolicy.KIND_TORNADO, 56, -1220, 0, 20, 0);
        var closer = StormWarningPolicy.assess(StormWarningPolicy.KIND_TORNADO, 56, -1200, 0, 20, 0);
        watch.record(first, AtmosphereWeatherAdapter.framesAt(live, 30), 30, 7, 8);
        assertTrue(StormWarningPolicy.decide(watch.pacing, true, first, 30).chime());
        var pair = AtmosphereWeatherAdapter.framesAt(live, 50);
        watch.record(closer, pair, 50, 7, 8);
        var decision = StormWarningPolicy.decide(watch.pacing, true, closer, 50);
        assertEquals(StormWarningPolicy.Action.NONE, decision.action());
        assertFalse(decision.chime());
        var t = watch.current(pair, 50, 7, 8);
        assertSame(closer, t);
        var pressure = BarometerReading.of(sample(pair));
        var lang = read(ASSETS + "lang/en_us");
        String prefix = "block.realistic_worldgen.barometer.";
        assertEquals("1013.3 hPa · Falling · Tornado closing · 1.2 km W", String.format(Locale.ROOT,
                lang.get(prefix + "tornado").getAsString(), pressure.formatted(),
                lang.get(prefix + "falling").getAsString(), StormWarningPolicy.distanceText(t.distance()),
                StormWarningPolicy.compass16(t.dx(), t.dz())));
        assertEquals(4, lang.get(prefix + "hurricane").getAsString().split("%s", -1).length - 1);
        watch.record(null, pair, 51, 7, 8);
        assertTrue(watch.pacing.active());
        assertNull(watch.current(pair, 51, 7, 8));
    }

    @Test void aCloseHurricaneQualifiesButDistantPassingOrStationaryWarningsDoNot() {
        var pair = AtmosphereWeatherAdapter.framesAt(series(Health.RUNNING, 1, 0, 0, 0), 50);
        var watch = new StormWarningService.Watch();
        var cyclone = StormWarningPolicy.KIND_CYCLONE;
        var direct = StormWarningPolicy.assess(cyclone, 58, 599, 3000, 0, -10);
        watch.record(direct, pair, 50, 7, 8);
        assertSame(direct, watch.current(pair, 50, 7, 8));
        for (var other : new StormWarningPolicy.Threat[]{
                StormWarningPolicy.assess(cyclone, 58, 600, 3000, 0, -10),
                StormWarningPolicy.assess(cyclone, 58, 0, 3001, 0, -10),
                StormWarningPolicy.assess(cyclone, 58, 0, 700, 0, 10),
                StormWarningPolicy.assess(cyclone, 32, 0, 700, 0, -10),
                StormWarningPolicy.assess(StormWarningPolicy.KIND_WATERSPOUT, 40, 0, 700, 0, -10),
                StormWarningPolicy.assess(StormWarningPolicy.KIND_TORNADO, 40, 0, 100, 0, 0)}) {
            assertNotNull(other);
            watch.record(other, pair, 50, 7, 8);
            assertNull(watch.current(pair, 50, 7, 8));
        }
    }

    @Test void neverShowAnOldTrackAfterTravelPausedFramesOrAClockJump() {
        var live = series(Health.RUNNING, 1, 4, -4, 4);
        var pair = AtmosphereWeatherAdapter.framesAt(live, 50);
        var watch = new StormWarningService.Watch();
        var t = StormWarningPolicy.assess(StormWarningPolicy.KIND_BAND_TORNADO, 55, 100, 0, -10, 0);
        watch.record(t, pair, 50, 7, 8);
        assertSame(t, watch.current(AtmosphereWeatherAdapter.framesAt(live, 69), 69, 7, 8));
        assertNull(watch.current(pair, 70, 7, 8));
        assertNull(watch.current(pair, 49, 7, 8));
        assertNull(watch.current(pair, 51, 7, 9));
        assertNull(watch.current(pair, 51, 9, 8));
        assertNull(watch.current(null, 51, 7, 8));
        assertNull(watch.current(AtmosphereWeatherAdapter.framesAt(live, 201), 51, 7, 8));
        assertNull(watch.current(AtmosphereWeatherAdapter.framesAt(live, 70), 51, 7, 8));
        assertNull(watch.current(AtmosphereWeatherAdapter.framesAt(live, 49), 51, 7, 8));
        var changed = series(Health.RUNNING, 2, 4, -4, 4);
        assertNull(watch.current(AtmosphereWeatherAdapter.framesAt(changed, 51), 51, 7, 8));
        var close = StormWarningPolicy.assess(StormWarningPolicy.KIND_TORNADO, 55, 5, 0, -10, 0);
        watch.record(close, pair, 50, 7, 8);
        assertNull(watch.current(AtmosphereWeatherAdapter.framesAt(live, 60), 60, 7, 8));
    }

    @Test void realPublishedFramesGiveOppositeTrendsAtEqualPressureAndLevelOff() {
        var cache = new BarometerReading.Cache();
        var trough = series(Health.RUNNING, 1, 4, -4, 4);
        var falling = cache.read(trough, 50, 0, 7, BarometerTests::sample);
        var rising = cache.read(trough, 150, 0, 7, BarometerTests::sample);
        assertEquals(1013.25f, falling.hPa(), .01);
        assertEquals(falling.hPa(), rising.hPa(), .01);
        assertEquals(Trend.FALLING, falling.trend());
        assertEquals(Trend.RISING, rising.trend());
        assertEquals(Trend.RISING, cache.read(trough, 100, 0, 7, BarometerTests::sample).trend());
        var stable = cache.read(series(Health.RUNNING, 2, -4, -4, -4), 100, 0, 7, BarometerTests::sample);
        assertEquals(Trend.STEADY, stable.trend());
        assertEquals("1009.3", stable.formatted());
        assertEquals(3, stable.dial());
    }

    private static WeatherFrame cyclone(int step, double x) {
        var grid = new AtmosGrid(1, 1, 512, 8, 512, PlanetConfig.Topology.BOUNDED);
        var state = new AtmosState(step, 100, 1);
        var storm = new TropicalCyclone();
        storm.id = 7;
        storm.stage = TropicalCyclone.Stage.HURRICANE;
        storm.x = x;
        storm.z = 8;
        storm.vmax = 45;
        storm.rmw = 900;
        state.cyclones.add(storm);
        return FrameQuantizer.build(state, new AtmosDiagnostics(1), grid, 1, 0, 0, 0);
    }

    @Test void inspectionFollowsTheLocalPressureThroughAStormEvenOnAFlatRegionalGrid() {
        var storm = new AtmosphereService.AtmosphereSnapshot(Health.RUNNING, "", cyclone(0, 958), cyclone(1, 908),
                cyclone(2, 958), 2, 50, 0, Long.MIN_VALUE, 2, 0, 0, 0, 0, 0, 0, 0, null, null, null);
        long station = BlockPos.asLong(8, 0, 8);
        var cache = new BarometerReading.Cache();
        var dial = cache.read(storm, 50, 0, station, BarometerTests::sample);
        var approach = cache.inspect(storm, 51, 0, station, p -> fail("dial already sampled"));
        assertEquals(dial.hPa(), approach.hPa());
        assertEquals(Trend.FALLING, approach.trend());
        assertSame(approach, cache.inspect(storm, 52, 0, station, p -> fail()));
        assertSame(BarometerReading.STALE, cache.inspect(storm, 52, 1, station, p -> fail()));
        assertEquals(Trend.RISING, cache.inspect(storm, 100, 0, station, BarometerTests::sample).trend());
        assertEquals(Trend.STEADY, cache.inspect(series(Health.RUNNING, 2, 0, 0, 0),
                100, 0, station, BarometerTests::sample).trend());
    }

    @Test void liveCacheCannotHideBacklogPauseOrChangeOfSource() {
        var cache = new BarometerReading.Cache();
        var live = series(Health.RUNNING, 1, 0, 2, 4);
        var first = cache.read(live, 50, 0, 2, BarometerTests::sample);
        assertTrue(first.live());
        assertSame(first, cache.read(live, 51, 0, 2, p -> fail("repeat sample")));
        assertNotSame(first, cache.read(live, 51, 0, 3, BarometerTests::sample));
        assertSame(BarometerReading.STALE, cache.read(live, 51, 1, 2, p -> fail()));
        assertSame(BarometerReading.STALE, cache.read(live, 201, 0, 2, p -> fail()));
        assertSame(BarometerReading.UNAVAILABLE, cache.read(null, 51, 0, 2, p -> fail()));
        for (var health : Health.values()) {
            if (health == Health.RUNNING) continue;
            assertFalse(cache.read(series(health, 1, 1, 2, 3), 51, 0, 2, p -> fail()).live());
        }
        assertEquals(Trend.FALLING, cache.read(series(Health.RUNNING, 2, 4, 2, 0), 51, 0, 2, BarometerTests::sample).trend());
    }

    @Test void elevenDialPositionsAndSignalsAreMonotoneWithZeroReservedForNoLiveData() {
        var sample = new WeatherSample();
        int previous = 0;
        for (int p = 800; p <= 1200; p++) {
            sample.pressureHpa = p;
            var reading = BarometerReading.of(sample);
            int signal = BarometerReading.signal(reading.live(), reading.dial());
            assertTrue(signal >= previous && signal <= previous + 1);
            assertEquals(0, BarometerReading.signal(false, reading.dial()));
            if (p == 1013) assertEquals(6, signal);
            previous = signal;
        }
        assertEquals(11, previous);
        sample.pressureHpa = Float.NaN;
        assertFalse(BarometerReading.of(sample).live());
        sample.pressureHpa = 1000;
        sample.tendencyHpaPerMin = Float.POSITIVE_INFINITY;
        assertFalse(BarometerReading.of(sample).live());
        sample.tendencyHpaPerMin = -.01f;
        assertEquals(Trend.STEADY, BarometerReading.of(sample).trend());
    }

    private static final Path RES = Path.of("src/main/resources");
    private static final String ASSETS = "assets/realistic_worldgen/";
    private static final String DATA = "data/realistic_worldgen/";
    private static final String ID = "realistic_worldgen:barometer";

    private static JsonObject read(String path) throws IOException {
        return JsonParser.parseString(Files.readString(RES.resolve(path + ".json"))).getAsJsonObject();
    }

    @Test void oneBucketInTheOrdinaryShapedRecipeAndCorrectUnlockAndDrop() throws IOException {
        var recipe = read(DATA + "recipe/barometer");
        assertEquals("minecraft:crafting_shaped", recipe.get("type").getAsString());
        var key = recipe.getAsJsonObject("key");
        assertEquals("realistic_worldgen:mercury_bucket", key.get("M").getAsString());
        assertEquals("realistic_worldgen:brass_ingot", key.get("B").getAsString());
        assertEquals("minecraft:glass_pane", key.get("G").getAsString());
        assertEquals(1, recipe.get("pattern").toString().chars().filter(c -> c == 'M').count());
        assertEquals(ID, recipe.getAsJsonObject("result").get("id").getAsString());
        assertEquals(ID, read(DATA + "advancement/recipes/tools/barometer").getAsJsonObject("rewards")
                .getAsJsonArray("recipes").get(0).getAsString());
        assertEquals(ID, read(DATA + "loot_table/blocks/barometer").getAsJsonArray("pools").get(0)
                .getAsJsonObject().getAsJsonArray("entries").get(0).getAsJsonObject().get("name").getAsString());
    }

    @Test void allOrientationsHaveStaticFacesAndEveryTrendHasATranslation() throws IOException {
        var variants = read(ASSETS + "blockstates/barometer").getAsJsonObject("variants");
        assertEquals(44, variants.size());
        int rotation = 0;
        for (String face : new String[]{"north", "east", "south", "west"}) {
            for (int dial = 0; dial <= 10; dial++) {
                var variant = variants.getAsJsonObject("facing=" + face + ",level=" + dial);
                String path = "block/barometer_level_" + dial;
                assertEquals(rotation, variant.get("y").getAsInt());
                assertEquals("realistic_worldgen:" + path, variant.get("model").getAsString());
                var model = read(ASSETS + "models/" + path);
                assertEquals("realistic_worldgen:" + path, model.getAsJsonObject("textures").get("face").getAsString());
                assertTrue(Files.isRegularFile(RES.resolve(ASSETS + "textures/" + path + ".png")));
            }
            rotation += 90;
        }
        var lang = read(ASSETS + "lang/en_us");
        for (Trend trend : Trend.values())
            assertTrue(lang.has("block.realistic_worldgen.barometer." + trend.name().toLowerCase(Locale.ROOT)));
    }
}
