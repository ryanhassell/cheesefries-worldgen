package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.atmosphere.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereService.Health;

class AnemometerTests {
    private static WeatherSample wind(float x, float z, float gust) {
        var s = new WeatherSample();
        s.windX = x;
        s.windZ = z;
        s.gust = gust;
        return s;
    }

    @Test void eastAndSouthComponentsAndGustAreCountedExactlyOnce() {
        var sample = wind(3, -4, 3);
        var reading = AnemometerReading.of(sample);
        assertEquals("ne", reading.heading());
        assertEquals("5.0", reading.windText());
        assertEquals("8.0", reading.peakText());
        assertEquals(5, reading.signal());
        sample.gust = 0;
        assertEquals(3, AnemometerReading.of(sample).signal());
        assertEquals(5, reading.signal());
        assertEquals("sw", AnemometerReading.of(wind(-3, 4, 0)).heading());
        assertEquals("n", AnemometerReading.of(wind(0, -5, 0)).heading());
        assertEquals("e", AnemometerReading.of(wind(5, 0, 0)).heading());
        assertEquals("s", AnemometerReading.of(wind(0, 5, 0)).heading());
        assertEquals("w", AnemometerReading.of(wind(-5, 0, 0)).heading());
    }

    @Test void freezingRainUsesCurrentOutdoorPhaseWithoutChangingTheWindOrHoldingAWarning() {
        var sample = wind(3, -4, 3);
        sample.rainIntensity = .2f;
        sample.airC = -4;
        var rain = AnemometerReading.of(sample);
        assertFalse(rain.freezingRain());
        sample.freezingRain = .5f;
        var live = series(Health.RUNNING, 1, 1);
        var ice = AnemometerReading.read(live, 50, 0, p -> sample);
        assertTrue(ice.freezingRain());
        assertEquals(rain.signal(), ice.signal());
        assertEquals(rain.windText(), ice.windText());
        assertEquals(rain.peakText(), ice.peakText());
        assertEquals(rain.heading(), ice.heading());
        // Held time, then loss of coverage, then a different source at the same tick.
        assertEquals(ice, AnemometerReading.read(live, 50, 0, p -> sample));
        assertFalse(AnemometerReading.read(live, 50, 1, p -> fail()).freezingRain());
        assertFalse(AnemometerReading.read(null, 50, 0, p -> fail()).freezingRain());
        sample.freezingRain = Math.nextDown(.5f);
        assertEquals(rain, AnemometerReading.read(series(Health.RUNNING, 2, 2), 50, 0, p -> sample));
        sample.freezingRain = 1;
        sample.hailMm = 5;
        assertFalse(AnemometerReading.of(sample).freezingRain());
        sample.hailMm = 0;
        sample.snowIntensity = .4f;
        sample.sleet = .4f;
        assertFalse(AnemometerReading.of(sample).freezingRain());
        sample.snowIntensity = sample.sleet = 0;
        sample.rainIntensity = Math.nextDown(.05f);
        assertFalse(AnemometerReading.of(sample).freezingRain());
        sample.rainIntensity = .051f;
        assertTrue(AnemometerReading.of(sample).freezingRain());
        sample.rainIntensity = .01f;
        assertFalse(AnemometerReading.of(sample).freezingRain());
        sample.rainIntensity = 0;
        assertFalse(AnemometerReading.of(sample).freezingRain());
        assertTrue(ice.freezingRain());
    }

    private static WeatherFrame stormFrame(int step) {
        var state = new AtmosState(step, 100, 1);
        var cell = new ConvectiveCell();
        cell.id = 73;
        cell.kind = ConvectiveCell.Kind.SUPERCELL;
        cell.stage = ConvectiveCell.Stage.MATURE;
        cell.age = 6000;
        cell.life = 16000;
        cell.r = 1000;
        cell.vx = 2;
        cell.x = 10 * step;
        cell.ro = 1200;
        cell.ringStrength = 12;
        cell.cpool = 5;
        cell.flashPerMin = 10;
        state.cells.add(cell);
        var d = new AtmosDiagnostics(1);
        d.setCoreRate(cell.id, .001);
        return FrameQuantizer.build(state, d, new AtmosGrid(1, 1, 512, 8, 512, PlanetConfig.Topology.BOUNDED), 1, 0, 0, 0);
    }

    @Test void onlyAProjectedCrossingOnManualUseMarksLiveWind() {
        var live = new AtmosphereService.AtmosphereSnapshot(Health.RUNNING, "", stormFrame(0), stormFrame(1),
                null, 1, 50, 0, Long.MIN_VALUE, 2, 0, 0, 0, 0, 0, 0, 0, null, null, null);
        var sample = wind(-8, 0, 2); // Surface wind opposes cell motion.
        sample.nearestCellId = 73;
        sample.nearestCoreBlocks = 100;
        sample.nearestCoreEtaTicks = 1000;
        sample.lightningPotential = .6f;
        sample.coldPool = 3;
        java.util.function.Supplier<AnemometerReading> click =
                () -> AnemometerReading.read(live, 50, 0, p -> sample, true, 905, 0);
        var normal = AnemometerReading.read(live, 50, 0, p -> sample);
        assertFalse(normal.stormNearing());
        assertEquals(normal, AnemometerReading.read(live, 50, 0, p -> sample, false, 905, 0));
        assertTrue(click.get().stormNearing());
        assertEquals(normal.signal(), click.get().signal());
        assertFalse(AnemometerReading.read(live, 50, 1, p -> fail(), true, 905, 0).stormNearing());
        sample.nearestCoreBlocks = 50;
        sample.nearestCoreEtaTicks = 2000; // 0.5 of 2 m/s radial. Closest pass is 1,017 blocks, outside r=1,000.
        assertFalse(click.get().stormNearing());
        sample.nearestCoreEtaTicks = WeatherSampler.NOT_APPROACHING;
        assertFalse(click.get().stormNearing());
        sample.nearestCoreEtaTicks = 1000;
        sample.nearestCoreBlocks = 100;
        sample.lightningPotential = 0;
        assertFalse(click.get().stormNearing());
        sample.lightningPotential = .6f;
        sample.coldPool = 0;
        assertFalse(click.get().stormNearing());
        sample.coldPool = 3;
        sample.nearestCellId++;
        assertFalse(click.get().stormNearing());
        sample.nearestCellId--;
        sample.rainIntensity = .2f;
        sample.freezingRain = 1;
        assertTrue(click.get().freezingRain());
        assertFalse(click.get().stormNearing());
        sample.freezingRain = 0;
        sample.nearestCoreBlocks = sample.nearestCoreEtaTicks = 0;
        assertFalse(click.get().stormNearing());
        sample.nearestCoreBlocks = 100;
        sample.nearestCoreEtaTicks = 1000;
        assertTrue(click.get().stormNearing());
        sample.windX = 0;
        assertFalse(click.get().stormNearing());
    }

    @Test void calmAndGaleAreDistinctFromBadData() {
        var calm = AnemometerReading.of(wind(0, 0, 0));
        assertEquals("calm", calm.heading());
        assertEquals(1, calm.signal());
        for (int step = 1; step <= 14; step++) {
            float edge = 2 * step;
            assertEquals(step, AnemometerReading.of(wind(0, Math.nextDown(edge), 0)).signal());
            assertEquals(step + 1, AnemometerReading.of(wind(-edge, 0, 0)).signal());
        }
        assertEquals(15, AnemometerReading.of(wind(120, -120, 60)).signal());
        assertEquals(0, AnemometerReading.of(null).signal());
        for (var invalid : new WeatherSample[]{wind(Float.NaN, 0, 1), wind(0, Float.POSITIVE_INFINITY, 1),
                wind(5, 8, -1), wind(1, 1, Float.NaN)})
            assertSame(AnemometerReading.UNAVAILABLE, AnemometerReading.of(invalid));
    }

    private static WeatherFrame frame(int step, long source) {
        var grid = new AtmosGrid(1, 1, 512, 8, 512, PlanetConfig.Topology.BOUNDED);
        var d = new AtmosDiagnostics(1);
        d.windX[0] = 6;
        d.windZ[0] = 8;
        return FrameQuantizer.build(new AtmosState(step, 100, 1), d, grid, source, 0, 0, 0);
    }

    private static AtmosphereService.AtmosphereSnapshot series(Health health, long source, long ahead) {
        return new AtmosphereService.AtmosphereSnapshot(health, "", frame(0, source), frame(1, source),
                frame(2, ahead), 2, 50, 0, Long.MIN_VALUE, 2, 0, 0, 0, 0, 0, 0, 0, null, null, null);
    }

    @Test void actualFramesGiveLiveWindThenDropImmediatelyOnStallOrSourceBreak() {
        var live = series(Health.RUNNING, 1, 1);
        for (long tick : new long[]{0, 50, 100, 150, 200}) {
            var reading = AnemometerReading.read(live, tick, 0, p -> p.sample(8, 65, 8, 64, null));
            assertEquals(AnemometerReading.Status.LIVE, reading.status());
            assertEquals("se", reading.heading());
            assertEquals(10, reading.speed(), .3);
            assertTrue(reading.peak() >= reading.speed());
        }
        assertSame(AnemometerReading.UNAVAILABLE, AnemometerReading.read(null, 50, 0, p -> fail()));
        assertSame(AnemometerReading.STALE, AnemometerReading.read(live, 50, 1, p -> fail()));
        for (long tick : new long[]{-1, 201})
            assertSame(AnemometerReading.STALE, AnemometerReading.read(live, tick, 0, p -> fail()));
        assertSame(AnemometerReading.STALE, AnemometerReading.read(series(Health.RUNNING, 1, 2), 150, 0, p -> fail()));
        for (var health : Health.values()) {
            if (health != Health.RUNNING)
                assertEquals(0, AnemometerReading.read(series(health, 1, 1), 50, 0, p -> fail()).signal());
        }
        assertEquals(2, AnemometerReading.read(live, 50, 0, p -> wind(0, 3, 0)).signal());
    }

    private static com.google.gson.JsonObject json(String path) throws IOException {
        return JsonParser.parseString(Files.readString(Path.of("src/main/resources", path + ".json"))).getAsJsonObject();
    }

    @Test void brassCrossHasOneInterchangeableJewelAndUnlocksTheBlock() throws IOException {
        String data = "data/realistic_worldgen/", id = "realistic_worldgen:anemometer";
        var recipe = json(data + "recipe/anemometer");
        assertEquals("[\" B \",\"BJB\",\" B \"]", recipe.get("pattern").toString());
        var keys = recipe.getAsJsonObject("key");
        assertEquals("realistic_worldgen:brass_ingot", keys.get("B").getAsString());
        var gems = keys.getAsJsonArray("J");
        assertEquals(3, gems.size());
        assertEquals(Set.of("realistic_worldgen:ruby", "realistic_worldgen:sapphire", "realistic_worldgen:scheelite"),
                Set.of(gems.get(0).getAsString(), gems.get(1).getAsString(), gems.get(2).getAsString()));
        assertEquals(id, recipe.getAsJsonObject("result").get("id").getAsString());
        assertEquals(1, recipe.getAsJsonObject("result").get("count").getAsInt());
        assertEquals(id, json(data + "advancement/recipes/tools/anemometer").getAsJsonObject("rewards")
                .getAsJsonArray("recipes").get(0).getAsString());
        assertEquals(id, json(data + "loot_table/blocks/anemometer").getAsJsonArray("pools").get(0)
                .getAsJsonObject().getAsJsonArray("entries").get(0).getAsJsonObject().get("name").getAsString());
    }

    @Test void inventoryUsesTheSameFullCubeForEverySignal() throws IOException {
        String assets = "assets/realistic_worldgen/", model = "realistic_worldgen:block/anemometer";
        assertEquals(model, json(assets + "items/anemometer").getAsJsonObject("model").get("model").getAsString());
        var variants = json(assets + "blockstates/anemometer").getAsJsonObject("variants");
        assertEquals(1, variants.size());
        assertEquals(model, variants.getAsJsonObject("").get("model").getAsString());
        var cube = json(assets + "models/block/anemometer");
        assertEquals("minecraft:block/cube_bottom_top", cube.get("parent").getAsString());
        for (String face : new String[]{"top", "side", "bottom"}) {
            assertEquals(model + "_" + face, cube.getAsJsonObject("textures").get(face).getAsString());
            assertTrue(Files.isRegularFile(Path.of("src/main/resources", assets + "textures/block/anemometer_" + face + ".png")));
        }
        var lang = json(assets + "lang/en_us");
        for (String key : new String[]{"reading", "freezing_rain", "nearing", "stale", "unavailable", "calm", "n", "ne", "e", "se", "s", "sw", "w", "nw"})
            assertTrue(lang.has("block.realistic_worldgen.anemometer." + key));
    }
}
