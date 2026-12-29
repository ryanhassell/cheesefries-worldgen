package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LocalStonecuttingTests {
    private static final String ROOT = "realistic_worldgen/";
    private static final Map<String, Integer> CUTS = Map.of(
            "stone_slab", 2, "stone_stairs", 1, "stone_bricks", 1, "cobblestone_wall", 1);

    private static JsonObject load(String name) throws IOException {
        try (var in = LocalStonecuttingTests.class.getResourceAsStream("/data/" + name + ".json")) {
            assertNotNull(in, name);
            return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @Test void onlyExistingLocalBuildingRecipesGetTheVanillaStoneYield() throws IOException {
        var rocks = load(ROOT + "recipe/cobblestone_from_local_stone").getAsJsonArray("ingredient");
        assertEquals(26, rocks.size());
        for (var entry : CUTS.entrySet()) {
            String out = entry.getKey();
            var table = load(ROOT + "recipe/" + out + "_from_local_stone");
            var cut = load(ROOT + "recipe/" + out + "_from_local_stone_stonecutting");
            assertEquals("minecraft:stonecutting", cut.get("type").getAsString());
            // Keep the direct list used on the wire. No join-time dependency on an item tag.
            assertEquals(rocks, table.getAsJsonObject("key").get("S"));
            assertEquals(rocks, cut.get("ingredient"));
            var result = cut.getAsJsonObject("result");
            assertEquals("minecraft:" + out, result.get("id").getAsString());
            assertEquals(table.getAsJsonObject("result").get("id"), result.get("id"));
            assertEquals(entry.getValue().intValue(), result.get("count").getAsInt());
        }
    }

    @Test void independentUnlockUsesTheOriginalRocksAndOnlyTheseFourCuts() throws IOException {
        var original = load(ROOT + "advancement/recipes/local_stone");
        var unlock = load(ROOT + "advancement/recipes/local_stone_cutting");
        assertEquals("minecraft:recipes/root", unlock.get("parent").getAsString());
        assertFalse(unlock.has("display"));
        assertEquals(original.get("criteria"), unlock.get("criteria"));
        var expected = new HashSet<String>();
        for (var out : CUTS.keySet()) expected.add("realistic_worldgen:" + out + "_from_local_stone_stonecutting");
        for (var key : unlock.getAsJsonObject("rewards").getAsJsonArray("recipes"))
            assertTrue(expected.remove(key.getAsString()), key.toString());
        assertTrue(expected.isEmpty());
    }
}
