package org.realisticworldgen.fabric;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.RockFamily;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class LocalStoneTests {
    private static JsonObject load(String path) throws IOException {
        try (var stream = LocalStoneTests.class.getResourceAsStream("/data/" + path + ".json")) {
            assertNotNull(stream, path);
            return JsonParser.parseString(new String(stream.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static Set<String> entries(JsonElement element) {
        // A joining client may not have any server-only item tags yet. Stonecutting sends
        // its ingredient over the network, so this must be a direct list of registered IDs.
        assertTrue(element.isJsonArray());
        Set<String> ids = new LinkedHashSet<>();
        for (var id : element.getAsJsonArray()) assertTrue(ids.add(id.getAsString()));
        return ids;
    }

    @Test void bothVanillaTagsAcceptRockFamiliesWithoutReplacingVanilla() throws IOException {
        var tools = load("minecraft/tags/item/stone_tool_materials");
        var crafting = load("minecraft/tags/item/stone_crafting_materials");
        assertFalse(tools.get("replace").getAsBoolean());
        assertEquals(tools, crafting);
        var rock = entries(tools.get("values"));
        for (var family : RockFamily.values()) {
            if (family.newRock) assertTrue(rock.contains("realistic_worldgen:" + family.id()));
        }
        assertEquals(26, rock.size());
        assertTrue(rock.containsAll(Set.of("realistic_worldgen:gabbro", "realistic_worldgen:anorthosite",
                "realistic_worldgen:phosphorite", "realistic_worldgen:mica_schist",
                "realistic_worldgen:dolostone", "realistic_worldgen:dunite", "realistic_worldgen:rhyolite",
                "realistic_worldgen:granitic_pegmatite")));
        for (var id : rock) {
            assertTrue(id.startsWith("realistic_worldgen:"));
            assertFalse(id.endsWith("_ore") || id.endsWith("_gravel") || id.contains("gilded"));
            assertNotNull(getClass().getResource("/assets/realistic_worldgen/items/" + id.split(":")[1] + ".json"), id);
        }
    }

    @Test void shardUnlockKeepsBothLocalStoneListsAndTheNarrowDetectorTag() throws IOException {
        String root = "realistic_worldgen/";
        String shard = "realistic_worldgen:rock_crystal_shard";
        var quartz = load(root + "tags/item/redstone_quartz");
        assertFalse(quartz.get("replace").getAsBoolean());
        assertEquals(Set.of("minecraft:quartz", shard), entries(quartz.get("values")));
        var unlock = load(root + "advancement/recipes/rock_crystal");
        var criterion = unlock.getAsJsonObject("criteria").getAsJsonObject("has_shard");
        assertEquals("minecraft:inventory_changed", criterion.get("trigger").getAsString());
        assertEquals(shard, criterion.getAsJsonObject("conditions").getAsJsonArray("items")
                .get(0).getAsJsonObject().get("items").getAsString());
        var learned = entries(unlock.getAsJsonObject("rewards").get("recipes"));
        assertEquals(7, learned.size());
        for (String name : Set.of("observer", "comparator")) {
            String recipe = root + "recipe/";
            var original = load(recipe + name + "_from_local_stone");
            assertEquals("minecraft:quartz", original.getAsJsonObject("key").get("Q").getAsString());
            var alternative = load(recipe + "rock_crystal/local_" + name);
            assertTrue(learned.contains("realistic_worldgen:rock_crystal/local_" + name));
            assertEquals(original.get("pattern"), alternative.get("pattern"));
            var keys = original.getAsJsonObject("key").deepCopy();
            keys.addProperty("Q", shard);
            assertEquals(keys, alternative.get("key"));
            assertEquals(original.get("result"), alternative.get("result"));
        }
    }

    @Test void localRecipesAreDiscoverableAndUseClientKnownStones() throws IOException {
        var rock = entries(load("minecraft/tags/item/stone_tool_materials").get("values"));
        var unlock = load("realistic_worldgen/advancement/recipes/local_stone");
        var found = unlock.getAsJsonObject("criteria").getAsJsonObject("has_rock")
                .getAsJsonObject("conditions").getAsJsonArray("items").get(0).getAsJsonObject();
        assertEquals(rock, entries(found.get("items")));
        var recipes = entries(unlock.getAsJsonObject("rewards").get("recipes"));
        assertEquals(16, recipes.size());
        for (var name : recipes) {
            assertTrue(name.startsWith("realistic_worldgen:"));
            var recipe = load(name.replace(":", "/recipe/"));
            JsonElement stone = switch (recipe.get("type").getAsString()) {
                case "minecraft:crafting_shaped" -> recipe.getAsJsonObject("key").get("S");
                case "minecraft:crafting_shapeless" -> recipe.getAsJsonArray("ingredients").get(0);
                default -> recipe.get("ingredient");
            };
            assertEquals(rock, entries(stone), name);
            String result = recipe.getAsJsonObject("result").get("id").getAsString();
            assertEquals(name.replace("realistic_worldgen:", "minecraft:").replace("_from_local_stone", ""), result);
        }
    }
}
