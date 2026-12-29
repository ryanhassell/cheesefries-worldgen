package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BeaconMetalTests {
    private static final String ID = "realistic_worldgen:";

    // Vanilla and Worldgen contribute separate resources at the same path.
    private static Set<String> additions(String tag) throws IOException {
        var found = new HashSet<String>();
        var files = BeaconMetalTests.class.getClassLoader().getResources("data/minecraft/tags/" + tag + ".json");
        while (files.hasMoreElements()) {
            try (var reader = new InputStreamReader(files.nextElement().openStream(), StandardCharsets.UTF_8)) {
                var file = JsonParser.parseReader(reader).getAsJsonObject();
                for (var value : file.getAsJsonArray("values")) {
                    var id = value.isJsonObject() ? value.getAsJsonObject().get("id").getAsString() : value.getAsString();
                    if (!id.startsWith(ID) && !id.startsWith("#" + ID)) continue;
                    assertFalse(file.has("replace") && file.get("replace").getAsBoolean(), tag);
                    boolean optional = value.isJsonObject() && value.getAsJsonObject().has("required")
                            && !value.getAsJsonObject().get("required").getAsBoolean();
                    assertEquals(id.equals(ID + "freshwater_pearl"), optional, id);
                    assertTrue(found.add(id.substring(ID.length())), id);
                }
            }
        }
        return found;
    }

    @Test void everySilverStorageAgeCountsButStonecutShapesDoNot() throws IOException {
        // One silver block yields four cut cubes at the stonecutter.
        assertEquals(Set.of("platinum_block", "silver_block", "film_silver_block", "black_silver_block",
                "waxed_silver_block", "waxed_film_silver_block", "waxed_black_silver_block"),
                additions("block/beacon_base_blocks"));
    }

    @Test void bothIngotsJoinTheExistingOptionalPearl() throws IOException {
        assertEquals(Set.of("silver_ingot", "platinum_ingot", "freshwater_pearl"),
                additions("item/beacon_payment_items"));
    }

    private static JsonObject data(String path) throws IOException {
        try (var in = BeaconMetalTests.class.getResourceAsStream("/data/realistic_worldgen/" + path + ".json")) {
            assertNotNull(in, path);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static JsonObject storageRecipe(String category, String name, String input) throws IOException {
        var unlock = data("advancement/recipes/" + category + "/" + name);
        assertEquals("minecraft:recipes/root", unlock.get("parent").getAsString());
        assertFalse(unlock.has("display"));
        var criteria = unlock.getAsJsonObject("criteria");
        String has = "has_" + input;
        assertEquals(Set.of(has, "has_the_recipe"), criteria.keySet());
        assertEquals("minecraft:inventory_changed", criteria.getAsJsonObject(has).get("trigger").getAsString());
        assertEquals(JsonParser.parseString("""
                {"items":[{"items":"%s"}]}
                """.formatted(ID + input)), criteria.getAsJsonObject(has).get("conditions"));
        var known = criteria.getAsJsonObject("has_the_recipe");
        assertEquals("minecraft:recipe_unlocked", known.get("trigger").getAsString());
        assertEquals(ID + name, known.getAsJsonObject("conditions").get("recipes").getAsString());
        assertEquals(JsonParser.parseString("""
                [["%s","has_the_recipe"]]
                """.formatted(has)), unlock.get("requirements"));
        assertEquals(JsonParser.parseString("""
                {"recipes":["%s"]}
                """.formatted(ID + name)), unlock.get("rewards"));
        return data("recipe/" + name);
    }

    @Test void finishedIngotsTeachTheFullBeaconBlockWithoutTestingASample() throws IOException {
        var pack = storageRecipe("building_blocks", "silver_block", "silver_ingot");
        assertEquals("minecraft:crafting_shaped", pack.get("type").getAsString());
        assertEquals(JsonParser.parseString("""
                ["###","###","###"]
                """), pack.get("pattern"));
        assertEquals(ID + "silver_ingot", pack.getAsJsonObject("key").get("#").getAsString());
        assertEquals(ID + "silver_block", pack.getAsJsonObject("result").get("id").getAsString());
        assertTrue(additions("block/beacon_base_blocks").contains("silver_block"));
    }

    @Test void onlyTheBrightStorageBlockTeachesTheNineIngotReturn() throws IOException {
        var unpack = storageRecipe("misc", "silver_ingot_from_silver_block", "silver_block");
        assertEquals("minecraft:crafting_shapeless", unpack.get("type").getAsString());
        assertEquals(JsonParser.parseString("""
                ["realistic_worldgen:silver_block"]
                """), unpack.get("ingredients"));
        assertEquals(ID + "silver_ingot", unpack.getAsJsonObject("result").get("id").getAsString());
        assertEquals(9, unpack.getAsJsonObject("result").get("count").getAsInt());
    }

    @Test void platinumPackingAndReturnUnlockFromTheMatchingMaterials() throws IOException {
        var pack = storageRecipe("building_blocks", "platinum_block", "platinum_ingot");
        assertEquals("minecraft:crafting_shaped", pack.get("type").getAsString());
        assertEquals(JsonParser.parseString("[\"###\",\"###\",\"###\"]"), pack.get("pattern"));
        assertEquals(ID + "platinum_ingot", pack.getAsJsonObject("key").get("#").getAsString());
        assertEquals(JsonParser.parseString("{\"id\":\"realistic_worldgen:platinum_block\"}"), pack.get("result"));

        var unpack = storageRecipe("misc", "platinum_ingot_from_platinum_block", "platinum_block");
        assertEquals("minecraft:crafting_shapeless", unpack.get("type").getAsString());
        assertEquals(JsonParser.parseString("[\"realistic_worldgen:platinum_block\"]"), unpack.get("ingredients"));
        assertEquals(ID + "platinum_ingot", unpack.getAsJsonObject("result").get("id").getAsString());
        assertEquals(9, unpack.getAsJsonObject("result").get("count").getAsInt());
    }
}
