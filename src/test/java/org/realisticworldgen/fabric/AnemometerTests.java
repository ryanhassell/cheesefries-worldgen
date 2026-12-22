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
        assertEquals(2, gems.size());
        assertEquals(Set.of("realistic_worldgen:ruby", "realistic_worldgen:sapphire"),
                Set.of(gems.get(0).getAsString(), gems.get(1).getAsString()));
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
        for (String key : new String[]{"reading", "stale", "unavailable", "calm", "n", "ne", "e", "se", "s", "sw", "w", "nw"})
            assertTrue(lang.has("block.realistic_worldgen.anemometer." + key));
    }
}
