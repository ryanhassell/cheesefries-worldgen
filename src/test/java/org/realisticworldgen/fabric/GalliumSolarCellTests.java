package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.DoubleSupplier;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.GalliumSolarCellBlock.power;

class GalliumSolarCellTests {
    private static final String ID = "realistic_worldgen:gallium_solar_cell";
    private static final String DATA = "data/realistic_worldgen/";
    private static final String ASSETS = "assets/realistic_worldgen/";
    private static final DoubleSupplier NO_WEATHER = () -> fail("Unnecessary cloud read");

    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void passingCloudChangesTheSignalAtFixedHourAndSkyLight() {
        assertEquals(15, power(15, 0, () -> 0));
        assertEquals(12, power(15, 0, () -> 0.2));
        assertEquals(8, power(15, 0, () -> 0.5));
        assertEquals(0, power(15, 0, () -> 1));
        assertEquals(15, power(15, 360, () -> 0));
        var calls = new AtomicInteger();
        assertEquals(3, power(12, 60, () -> {
            calls.incrementAndGet();
            return 0.5;
        }));
        assertEquals(1, calls.get());
        assertEquals(6, power(12, 300, () -> 0));
        assertEquals(40, GalliumSolarCellBlock.PERIOD);
    }

    @Test void darknessAndTheHorizonDoNotReadClouds() {
        assertEquals(0, power(0, 0, NO_WEATHER));
        for (double angle : new double[]{89, 90, 180, 270, 271, Double.NaN})
            assertEquals(0, power(15, angle, NO_WEATHER));
        assertEquals(15, power(17, 0, () -> -1));
        assertEquals(0, power(15, 0, () -> 2));
        assertEquals(0, power(15, 0, () -> Double.NaN));
    }

    @Test void increasingCoverCannotBrightenThePanel() {
        for (int sky = 0; sky <= 15; sky++) for (int angle = 0; angle < 360; angle += 5) {
            int prior = sky;
            for (int step = 0; step <= 10; step++) {
                double cover = step / 10.0;
                int now = power(sky, angle, () -> cover);
                assertTrue(now >= 0 && now <= prior);
                prior = now;
            }
            assertEquals(0, prior);
        }
    }

    private static JsonObject json(String path) throws IOException {
        try (var stream = GalliumSolarCellTests.class.getResourceAsStream("/" + path + ".json")) {
            assertNotNull(stream, path);
            return JsonParser.parseString(new String(stream.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @Test void detectorUnlockAndUpgradeLeaveTheSwitchRecipeIntact() throws IOException {
        var recipe = json(DATA + "recipe/gallium_solar_cell");
        assertEquals("minecraft:crafting_shapeless", recipe.get("type").getAsString());
        assertFalse(recipe.get("show_notification").getAsBoolean());
        assertEquals(List.of("minecraft:daylight_detector", "realistic_worldgen:gallium_nugget"),
                recipe.getAsJsonArray("ingredients").asList().stream().map(v -> v.getAsString()).toList());
        assertEquals(ID, recipe.getAsJsonObject("result").get("id").getAsString());
        assertEquals(1, recipe.getAsJsonObject("result").get("count").getAsInt());
        assertEquals("realistic_worldgen:gallium_switch", json(DATA + "recipe/gallium_switch")
                .getAsJsonObject("result").get("id").getAsString());
        var unlock = json(DATA + "advancement/recipes/redstone/gallium_solar_cell");
        assertFalse(unlock.toString().contains("gallium_nugget"));
        var criteria = unlock.getAsJsonObject("criteria");
        assertEquals(Set.of("has_detector", "has_the_recipe"), criteria.keySet());
        assertEquals("minecraft:daylight_detector", criteria.getAsJsonObject("has_detector").getAsJsonObject("conditions")
                .getAsJsonArray("items").get(0).getAsJsonObject().get("items").getAsString());
        assertEquals(ID, unlock.getAsJsonObject("rewards").getAsJsonArray("recipes").get(0).getAsString());
        var pool = json(DATA + "loot_table/blocks/gallium_solar_cell").getAsJsonArray("pools").get(0).getAsJsonObject();
        assertEquals(1, pool.get("rolls").getAsInt());
        assertEquals(ID, pool.getAsJsonArray("entries").get(0).getAsJsonObject().get("name").getAsString());
    }

    @Test void everyPowerStateAndTheInventoryShareDetectorGeometryAndTheSelectedFaces() throws IOException {
        String model = "realistic_worldgen:block/gallium_solar_cell";
        var variants = json(ASSETS + "blockstates/gallium_solar_cell").getAsJsonObject("variants");
        assertEquals(Set.of(""), variants.keySet());
        assertEquals(model, variants.getAsJsonObject("").get("model").getAsString());
        assertEquals(model, json(ASSETS + "items/gallium_solar_cell").getAsJsonObject("model").get("model").getAsString());
        var slab = json(ASSETS + "models/block/gallium_solar_cell");
        assertEquals("minecraft:block/template_daylight_detector", slab.get("parent").getAsString());
        for (var face : List.of("top", "side")) {
            assertEquals(model + "_a_" + face, slab.getAsJsonObject("textures").get(face).getAsString());
            try (var in = getClass().getResourceAsStream("/" + ASSETS + "textures/block/gallium_solar_cell_a_" + face + ".png")) {
                assertNotNull(in);
                var image = javax.imageio.ImageIO.read(in);
                assertEquals(16, image.getWidth());
                assertEquals(16, image.getHeight());
            }
        }
    }
}
