package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.ageing.ShapeAssets;
import static org.junit.jupiter.api.Assertions.*;

class GarnetPolishTests {
    private static final String MOD = "realistic_worldgen";
    private static final String DATA = "data/" + MOD + "/";
    private static final String ART = "assets/" + MOD + "/";
    private static final Map<String, String> SOURCES = Map.of(
            "polished_jaspilite", "jaspilite", "schist_flagstone", "mica_schist");

    private JsonObject read(String file) throws IOException {
        try (var in = getClass().getResourceAsStream("/" + file)) {
            assertNotNull(in, file);
            return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @Test void eightMatchingStonesAndOneLooseGemWithoutAnInventoryReveal() throws IOException {
        for (var source : SOURCES.entrySet()) {
            String base = source.getKey(), id = MOD + ":" + base;
            var recipe = read(DATA + "recipe/workshop/" + base + ".json");
            assertEquals("minecraft:crafting_shaped", recipe.get("type").getAsString());
            assertFalse(recipe.get("show_notification").getAsBoolean());
            assertEquals(JsonParser.parseString("[\"SSS\",\"SXS\",\"SSS\"]"), recipe.get("pattern"));
            assertEquals(MOD + ":" + source.getValue(), recipe.getAsJsonObject("key").get("S").getAsString());
            assertEquals(MOD + ":garnet", recipe.getAsJsonObject("key").get("X").getAsString());
            assertEquals(id, recipe.getAsJsonObject("result").get("id").getAsString());
            assertEquals(8, recipe.getAsJsonObject("result").get("count").getAsInt());
            assertNull(getClass().getResource("/" + DATA + "advancement/recipes/workshop/" + base + ".json"));
            var unlock = read(DATA + "advancement/recipes/building_blocks/" + base + "_shapes.json");
            var condition = unlock.getAsJsonObject("criteria").getAsJsonObject("has_polished_stone");
            assertEquals("minecraft:inventory_changed", condition.get("trigger").getAsString());
            assertEquals(id, condition.getAsJsonObject("conditions").getAsJsonArray("items")
                    .get(0).getAsJsonObject().get("items").getAsString());
            var ids = new HashSet<String>();
            for (var suffix : List.of("_slab", "_stairs", "_wall")) {
                ids.add(id + suffix);
                ids.add(id + suffix + "_from_" + base + "_stonecutting");
            }
            for (var reward : unlock.getAsJsonObject("rewards").getAsJsonArray("recipes"))
                assertTrue(ids.remove(reward.getAsString()), reward.toString());
            assertTrue(ids.isEmpty());
        }
    }

    @Test void twoMatchingSlabsRecoverOnlyTheirFinishedBlock() throws IOException {
        for (String base : SOURCES.keySet()) {
            String name = base + "_from_slabs";
            String block = MOD + ":" + base, slab = block + "_slab";
            var recipe = read(DATA + "recipe/" + name + ".json");
            assertEquals("minecraft:crafting_shapeless", recipe.get("type").getAsString());
            assertEquals(List.of(slab, slab), recipe.getAsJsonArray("ingredients").asList().stream()
                    .map(e -> e.getAsString()).toList());
            assertEquals(block, recipe.getAsJsonObject("result").get("id").getAsString());
            assertEquals(1, recipe.getAsJsonObject("result").get("count").getAsInt());
            var unlock = read(DATA + "advancement/recipes/building_blocks/" + name + ".json");
            var trigger = unlock.getAsJsonObject("criteria").getAsJsonObject("has_slab");
            assertEquals("minecraft:inventory_changed", trigger.get("trigger").getAsString());
            assertEquals(slab, trigger.getAsJsonObject("conditions").getAsJsonArray("items")
                    .get(0).getAsJsonObject().get("items").getAsString());
            var rewards = unlock.getAsJsonObject("rewards").getAsJsonArray("recipes");
            assertEquals(1, rewards.size());
            assertEquals(MOD + ":" + name, rewards.get(0).getAsString());
        }
    }

    @Test void oneBlockTileForAllFormsAndExactShapeFiles() throws IOException {
        var lang = read(ART + "lang/en_us.json");
        for (String base : SOURCES.keySet()) {
            String tile = MOD + ":block/" + base;
            assertNotNull(getClass().getResource("/" + ART + "textures/block/" + base + ".png"), base);
            var model = read(ART + "models/block/" + base + ".json");
            assertEquals("minecraft:block/cube_all", model.get("parent").getAsString());
            assertEquals(tile, model.getAsJsonObject("textures").get("all").getAsString());
            assertEquals(tile, read(ART + "items/" + base + ".json").getAsJsonObject("model").get("model").getAsString());
            for (var entry : ShapeAssets.files(MOD, base, tile, true, tile).entrySet())
                assertEquals(entry.getValue(), read(entry.getKey()), entry.getKey());
            for (var suffix : List.of("", "_slab", "_stairs", "_wall")) {
                String path = base + suffix;
                assertFalse(lang.get("block." + MOD + "." + path).getAsString().isBlank());
                assertNull(getClass().getResource("/" + ART + "textures/item/" + path + ".png"));
                assertNull(SampleCatalog.family(net.minecraft.resources.Identifier.fromNamespaceAndPath(MOD, path)));
            }
        }
    }
}
