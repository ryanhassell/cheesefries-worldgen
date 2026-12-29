package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.ageing.ShapeAssets;

import static org.junit.jupiter.api.Assertions.*;

class LateriteBrickTests {
    private static final String MOD = "realistic_worldgen";
    private static final String DATA = "data/" + MOD + "/";
    private static final String ART = "assets/" + MOD + "/";
    private static final String SOFT = "soft_laterite_bricks";
    private static final String HARD = "hardened_laterite_bricks";

    private JsonObject read(String path) throws IOException {
        try (var in = getClass().getResourceAsStream("/" + path)) {
            assertNotNull(in, path);
            return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private List<String> unlocks(String name, String input) throws IOException {
        var advancement = read(DATA + "advancement/recipes/building_blocks/" + name + ".json");
        var criteria = advancement.getAsJsonObject("criteria");
        assertEquals(1, criteria.size());
        var trigger = criteria.entrySet().iterator().next().getValue().getAsJsonObject();
        assertEquals("minecraft:inventory_changed", trigger.get("trigger").getAsString());
        assertEquals(MOD + ":" + input, trigger.getAsJsonObject("conditions").getAsJsonArray("items")
                .get(0).getAsJsonObject().get("items").getAsString());
        return advancement.getAsJsonObject("rewards").getAsJsonArray("recipes")
                .asList().stream().map(e -> e.getAsString()).toList();
    }

    @Test void cutOneRawBlockAndUnlockShapesOnlyOnHardBrick() throws IOException {
        String cut = SOFT + "_from_laterite_stonecutting";
        var saw = read(DATA + "recipe/" + cut + ".json");
        assertEquals("minecraft:stonecutting", saw.get("type").getAsString());
        assertEquals(MOD + ":laterite", saw.get("ingredient").getAsString());
        assertEquals(MOD + ":" + SOFT, saw.getAsJsonObject("result").get("id").getAsString());
        assertEquals(1, saw.getAsJsonObject("result").get("count").getAsInt());
        assertEquals(List.of(MOD + ":" + cut), unlocks(cut, "laterite"));

        var shapes = unlocks(HARD + "_shapes", HARD);
        assertEquals(6, shapes.size());
        for (String suffix : List.of("_slab", "_stairs", "_wall")) {
            String output = MOD + ":" + HARD + suffix;
            assertTrue(shapes.contains(output));
            assertTrue(shapes.contains(output + "_from_" + HARD + "_stonecutting"));
            assertNull(getClass().getResource("/" + ART + "blockstates/" + SOFT + suffix + ".json"));
        }
        String rejoin = HARD + "_from_slabs";
        assertEquals(List.of(MOD + ":" + rejoin), unlocks(rejoin, HARD + "_slab"));
        var recipe = read(DATA + "recipe/" + rejoin + ".json");
        assertEquals("minecraft:crafting_shapeless", recipe.get("type").getAsString());
        var slab = MOD + ":" + HARD + "_slab";
        assertEquals(List.of(slab, slab), recipe.getAsJsonArray("ingredients").asList().stream()
                .map(e -> e.getAsString()).toList());
        assertEquals(MOD + ":" + HARD, recipe.getAsJsonObject("result").get("id").getAsString());
        assertEquals(1, recipe.getAsJsonObject("result").get("count").getAsInt());
    }

    @Test void twoCubeFacesAndOnlyTheHardenedShapeFamily() throws IOException {
        var lang = read(ART + "lang/en_us.json");
        for (String name : List.of(SOFT, HARD, HARD + "_stairs", HARD + "_slab", HARD + "_wall")) {
            assertFalse(lang.get("block." + MOD + "." + name).getAsString().isBlank());
            assertNull(SampleCatalog.family(Identifier.fromNamespaceAndPath(MOD, name)));
        }
        for (String base : List.of(SOFT, HARD)) {
            String tile = MOD + ":block/" + base;
            var cube = read(ART + "models/block/" + base + ".json");
            assertEquals("minecraft:block/cube_all", cube.get("parent").getAsString());
            assertEquals(tile, cube.getAsJsonObject("textures").get("all").getAsString());
            assertEquals(tile, read(ART + "items/" + base + ".json").getAsJsonObject("model").get("model").getAsString());
        }
        String tile = MOD + ":block/" + HARD;
        for (var entry : ShapeAssets.files(MOD, HARD, tile, true, tile).entrySet())
            assertEquals(entry.getValue(), read(entry.getKey()), entry.getKey());
    }
}
