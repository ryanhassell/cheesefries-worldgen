package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MetalStorageUnlockTests {
    private static final String ID = "realistic_worldgen:";

    private static JsonObject data(String path) throws IOException {
        try (var in = MetalStorageUnlockTests.class.getResourceAsStream("/data/realistic_worldgen/" + path + ".json")) {
            assertNotNull(in, path);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static JsonObject unlock(String category, String name, String input) throws IOException {
        var file = data("advancement/recipes/" + category + "/" + name);
        assertFalse(file.has("display"));
        assertEquals("minecraft:recipes/root", file.get("parent").getAsString());
        assertNull(SampleCatalog.family(Identifier.parse(ID + input)), input);
        String has = "has_" + input;
        var criteria = file.getAsJsonObject("criteria");
        assertEquals(2, criteria.size());
        var got = criteria.getAsJsonObject(has);
        assertEquals("minecraft:inventory_changed", got.get("trigger").getAsString());
        assertEquals(JsonParser.parseString("""
                {"items":[{"items":"%s"}]}
                """.formatted(ID + input)), got.get("conditions"));
        var known = criteria.getAsJsonObject("has_the_recipe");
        assertEquals("minecraft:recipe_unlocked", known.get("trigger").getAsString());
        assertEquals(ID + name, known.getAsJsonObject("conditions").get("recipes").getAsString());
        assertEquals(JsonParser.parseString("""
                [["%s","has_the_recipe"]]
                """.formatted(has)), file.get("requirements"));
        assertEquals(JsonParser.parseString("""
                {"recipes":["%s"]}
                """.formatted(ID + name)), file.get("rewards"));
        return data("recipe/" + name);
    }

    @Test void finishedBronzePacksAndOnlyBrightBronzeUnpacks() throws IOException {
        var pack = unlock("building_blocks", "bronze_block", "bronze_ingot");
        assertEquals(JsonParser.parseString("""
                ["###","###","###"]
                """), pack.get("pattern"));
        assertEquals(ID + "bronze_ingot", pack.getAsJsonObject("key").get("#").getAsString());
        assertEquals(ID + "bronze_block", pack.getAsJsonObject("result").get("id").getAsString());
        var unpack = unlock("misc", "bronze_ingot_from_bronze_block", "bronze_block");
        assertEquals(JsonParser.parseString("""
                ["realistic_worldgen:bronze_block"]
                """), unpack.get("ingredients"));
        assertEquals(ID + "bronze_ingot", unpack.getAsJsonObject("result").get("id").getAsString());
        assertEquals(9, unpack.getAsJsonObject("result").get("count").getAsInt());
    }

    @Test void finishedLeadAlsoTeachesRiverBootsWithoutIdentifyingSamples() throws IOException {
        var unpack = data("recipe/lead_ingot_from_lead_block");
        assertEquals(ID + "lead_ingot", unpack.getAsJsonObject("result").get("id").getAsString());
        var boots = unlock("combat", "lead_boots", "lead_ingot");
        assertEquals(JsonParser.parseString("""
                {"X":"realistic_worldgen:lead_ingot"}
                """), boots.get("key"));
        assertEquals(JsonParser.parseString("""
                ["X X","X X"]
                """), boots.get("pattern"));
        assertEquals(ID + "lead_boots", boots.getAsJsonObject("result").get("id").getAsString());
        assertEquals("lead", SampleCatalog.family(Identifier.parse(ID + "raw_lead")));
        assertEquals("lead", SampleCatalog.family(Identifier.parse(ID + "lead_nugget")));
    }

    @Test void waxRecipeFollowsTheExactFullBlockInHand() throws IOException {
        for (var block : List.of("bronze_block", "brown_bronze_block", "green_bronze_block",
                "silver_block", "film_silver_block", "black_silver_block")) {
            var recipe = unlock("building_blocks", "waxed_" + block + "_from_honeycomb", block);
            assertEquals(JsonParser.parseString("""
                    ["%s","minecraft:honeycomb"]
                    """.formatted(ID + block)), recipe.get("ingredients"));
            assertEquals(ID + "waxed_" + block, recipe.getAsJsonObject("result").get("id").getAsString());
        }
    }
}
