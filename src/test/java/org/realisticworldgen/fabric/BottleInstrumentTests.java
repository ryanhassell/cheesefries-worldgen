package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BottleInstrumentTests {
    private static final String NS = "realistic_worldgen:";

    private JsonObject data(String name) throws IOException {
        try (var stream = getClass().getResourceAsStream("/data/realistic_worldgen/" + name + ".json")) {
            assertNotNull(stream, name);
            return JsonParser.parseString(new String(stream.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @Test void eachInstrumentHasADistinctGridAndKeepsItsExistingItem() throws IOException {
        for (String name : List.of("thermometer", "barometer")) {
            boolean dial = name.equals("barometer");
            var recipe = data("recipe/" + name + "_from_bottle");
            assertEquals("minecraft:crafting_shapeless", recipe.get("type").getAsString());
            assertFalse(recipe.get("show_notification").getAsBoolean());
            var cost = new HashMap<String, Integer>();
            for (var ingredient : recipe.getAsJsonArray("ingredients")) cost.merge(ingredient.getAsString(), 1, Integer::sum);
            assertEquals(Map.of(NS + "gallium_nugget", 3, NS + "tin_nugget", 1, "minecraft:glass_bottle", 1,
                    NS + "brass_ingot", dial ? 3 : 1, "minecraft:glass_pane", dial ? 1 : 2), cost);
            var original = data("recipe/" + name);
            assertEquals(NS + (dial ? "mercury_bucket" : "quicksilver_cinnabar"),
                    original.getAsJsonObject("key").get(dial ? "M" : "Q").getAsString());
            assertEquals(original.get("result"), recipe.get("result"));
            assertNull(SampleCatalog.family(Identifier.parse(NS + name)));
            var pools = data("loot_table/blocks/" + name).getAsJsonArray("pools");
            assertEquals(1, pools.size());
            assertEquals(NS + name, pools.get(0).getAsJsonObject().getAsJsonArray("entries")
                    .get(0).getAsJsonObject().get("name").getAsString());
        }
    }

    @Test void unlockOnBrassOrExistingRecipeAndNeverOnUnknownSamples() throws IOException {
        for (String name : List.of("thermometer_from_bottle", "barometer_from_bottle")) {
            var unlock = data("advancement/recipes/tools/" + name);
            var criteria = unlock.getAsJsonObject("criteria");
            assertEquals(Set.of("has_brass", "has_the_recipe"), criteria.keySet());
            assertFalse(unlock.has("display"));
            var brass = criteria.getAsJsonObject("has_brass");
            assertEquals("minecraft:inventory_changed", brass.get("trigger").getAsString());
            assertEquals(NS + "brass_ingot", brass.getAsJsonObject("conditions").getAsJsonArray("items")
                    .get(0).getAsJsonObject().get("items").getAsString());
            assertEquals(NS + name, criteria.getAsJsonObject("has_the_recipe")
                    .getAsJsonObject("conditions").get("recipes").getAsString());
            assertEquals(JsonParser.parseString("[[\"has_brass\",\"has_the_recipe\"]]"), unlock.get("requirements"));
            assertEquals(List.of(NS + name), unlock.getAsJsonObject("rewards").getAsJsonArray("recipes")
                    .asList().stream().map(e -> e.getAsString()).toList());
        }
    }
}
