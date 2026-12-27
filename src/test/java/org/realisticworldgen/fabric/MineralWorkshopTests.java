package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MineralWorkshopTests {
    /** The guide learns from completed uses. No named sample in a recipe ID or inventory unlock. */
    @Test void eachUseCostsOneSpecimenAndKeepsItsIdentityOutOfUnlocks() throws IOException {
        for (String row : List.of("fired_pigment cobaltite", "drawing_black graphite", "sketch_map graphite",
                "white_pigment barite", "red_star celestine", "dark_clay pyrolusite", "lined_furnace magnesite",
                "smoked_glass zircon", "golden_glass monazite", "alloy_pick molybdenite",
                "seamed_cauldron bismuthinite", "soft_glaze spodumene", "reinforced_table columbite")) {
            var pair = row.split(" ");
            String root = "/data/realistic_worldgen/";
            String file = "workshop/" + pair[0] + ".json";
            String sample = "realistic_worldgen:" + pair[1];
            assertFalse(file.contains(pair[1]));
            assertNull(getClass().getResource(root + "advancement/recipes/" + file));
            try (var in = getClass().getResourceAsStream(root + "recipe/" + file)) {
                assertNotNull(in, file);
                var recipe = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
                assertFalse(recipe.get("show_notification").getAsBoolean(), file);
                assertTrue(recipe.getAsJsonObject("result").get("id").getAsString().startsWith("minecraft:"), file);
                if (recipe.has("pattern")) {
                    assertEquals(sample, recipe.getAsJsonObject("key").get("X").getAsString(), file);
                    long count = recipe.getAsJsonArray("pattern").asList().stream()
                            .flatMapToInt(r -> r.getAsString().chars()).filter(c -> c == 'X').count();
                    assertEquals(1, count, file);
                } else if (recipe.has("ingredients")) {
                    assertEquals(1, recipe.getAsJsonArray("ingredients").asList().stream()
                            .filter(i -> sample.equals(i.getAsString())).count(), file);
                } else assertEquals(sample, recipe.get("ingredient").getAsString(), file);
            }
        }
    }
}
