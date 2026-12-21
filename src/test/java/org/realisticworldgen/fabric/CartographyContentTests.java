package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CartographyContentTests {
    private static JsonObject read(String file) throws IOException {
        return JsonParser.parseString(Files.readString(Path.of("src/main/resources", file + ".json"))).getAsJsonObject();
    }

    @ParameterizedTest @ValueSource(strings = {"atlas", "globe"})
    void emptyMapUnlocksTheMatchingToolAndModel(String name) throws IOException {
        String id = "realistic_worldgen:" + name;
        String data = "data/realistic_worldgen/";
        var unlock = read(data + "advancement/recipes/tools/" + name);
        var map = unlock.getAsJsonObject("criteria").getAsJsonObject("has_map")
                .getAsJsonObject("conditions").getAsJsonArray("items").get(0).getAsJsonObject();
        assertEquals("minecraft:map", map.get("items").getAsString());
        assertEquals(id, unlock.getAsJsonObject("rewards").getAsJsonArray("recipes").get(0).getAsString());
        assertEquals(id, read(data + "recipe/" + name).getAsJsonObject("result").get("id").getAsString());

        String assets = "assets/realistic_worldgen/";
        boolean placed = name.equals("globe");
        String model = "realistic_worldgen:" + (placed ? "block/" : "item/") + name;
        assertEquals(model, read(assets + "items/" + name).getAsJsonObject("model").get("model").getAsString());
        if (!placed) {
            assertEquals(model, read(assets + "models/item/" + name).getAsJsonObject("textures").get("layer0").getAsString());
            return;
        }
        var variants = read(assets + "blockstates/globe").getAsJsonObject("variants");
        String[] directions = {"north", "east", "south", "west"};
        for (int i = 0; i < directions.length; i++) {
            var variant = variants.getAsJsonObject("facing=" + directions[i]);
            assertEquals(model, variant.get("model").getAsString());
            assertEquals(i * 90, variant.get("y").getAsInt());
        }
        assertEquals(model, read(assets + "models/block/globe").getAsJsonObject("textures").get("globe").getAsString());
        var pool = read(data + "loot_table/blocks/globe").getAsJsonArray("pools").get(0).getAsJsonObject();
        assertEquals(1, pool.get("rolls").getAsInt());
        assertEquals(id, pool.getAsJsonArray("entries").get(0).getAsJsonObject().get("name").getAsString());
    }

    @org.junit.jupiter.api.Test
    void telescopeUsesTheProspectorsLensAndMetals() throws IOException {
        var recipe = read("data/realistic_worldgen/recipe/telescope");
        var key = recipe.getAsJsonObject("key");
        assertEquals("realistic_worldgen:hand_lens", key.get("L").getAsString());
        assertEquals("realistic_worldgen:brass_ingot", key.get("B").getAsString());
        assertEquals("realistic_worldgen:silver_ingot", key.get("S").getAsString());
        assertEquals("realistic_worldgen:telescope", recipe.getAsJsonObject("result").get("id").getAsString());
    }

    @org.junit.jupiter.api.Test
    void standAndTelescopeUseSeparateModels() throws IOException {
        String assets = "assets/realistic_worldgen/";
        var state = read(assets + "blockstates/telescope_stand").getAsJsonObject("variants");
        assertEquals(8, state.size());
        for (String facing : new String[]{"north", "east", "south", "west"}) {
            for (boolean mounted : new boolean[]{true, false}) {
                String name = mounted ? "mounted_telescope" : "telescope_stand";
                var variant = state.getAsJsonObject("facing=" + facing + ",mounted=" + mounted);
                assertEquals("realistic_worldgen:block/" + name, variant.get("model").getAsString());
                org.junit.jupiter.api.Assertions.assertTrue(read(assets + "models/block/" + name)
                        .getAsJsonArray("elements").size() > 1);
            }
        }
        var item = read(assets + "items/telescope").getAsJsonObject("model");
        assertEquals("minecraft:display_context", item.get("property").getAsString());
        assertEquals("realistic_worldgen:item/telescope_in_hand",
                item.getAsJsonObject("fallback").get("model").getAsString());
        org.junit.jupiter.api.Assertions.assertTrue(read(assets + "models/item/telescope_in_hand")
                .getAsJsonArray("elements").size() > 1);
    }
}
