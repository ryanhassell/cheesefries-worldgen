package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class PolishedOnyxTests {
    private static final Path ROOT = Path.of("src/main/resources");
    private static final String DATA = "data/realistic_worldgen/";
    private static final String ART = "assets/realistic_worldgen/";
    private static final String RAW = "realistic_worldgen:cave_onyx";
    private static final String FINISH = "realistic_worldgen:polished_cave_onyx";

    private static JsonObject json(String path) throws IOException {
        return JsonParser.parseString(Files.readString(ROOT.resolve(path + ".json"))).getAsJsonObject();
    }

    @Test void personalGridPreservesStoneCount() throws IOException {
        var recipe = json(DATA + "recipe/polished_cave_onyx");
        assertEquals("minecraft:crafting_shaped", recipe.get("type").getAsString());
        assertEquals(JsonParser.parseString("[\"SS\",\"SS\"]"), recipe.get("pattern"));
        assertEquals(new JsonPrimitive(RAW), recipe.getAsJsonObject("key").get("S"));
        var result = recipe.getAsJsonObject("result");
        assertEquals(FINISH, result.get("id").getAsString());
        assertEquals(4, result.get("count").getAsInt());
        assertFalse(result.has("components"));
    }

    @Test void quarryingUnlocksOnlyTheBuildingRecipe() throws IOException {
        var unlock = json(DATA + "advancement/recipes/building_blocks/polished_cave_onyx");
        assertFalse(unlock.has("display"));
        var criteria = unlock.getAsJsonObject("criteria");
        var quarry = criteria.getAsJsonObject("has_cave_onyx");
        assertEquals("minecraft:inventory_changed", quarry.get("trigger").getAsString());
        assertEquals(JsonParser.parseString("[{\"items\":\"" + RAW + "\"}]"),
                quarry.getAsJsonObject("conditions").get("items"));
        assertEquals(JsonParser.parseString("[[\"has_the_recipe\",\"has_cave_onyx\"]]"), unlock.get("requirements"));
        assertEquals(FINISH, criteria.getAsJsonObject("has_the_recipe").getAsJsonObject("conditions").get("recipes").getAsString());
        assertEquals(JsonParser.parseString("{\"recipes\":[\"" + FINISH + "\"]}"), unlock.get("rewards"));
    }

    @Test void polishedStoneKeepsTheQuarryToolAndDropsItself() throws IOException {
        var picks = json("data/minecraft/tags/block/mineable/pickaxe").getAsJsonArray("values");
        assertTrue(picks.contains(new JsonPrimitive(RAW)) && picks.contains(new JsonPrimitive(FINISH)));
        var raw = json(DATA + "loot_table/blocks/cave_onyx");
        assertEquals(JsonParser.parseString(raw.toString().replace("cave_onyx", "polished_cave_onyx")),
                json(DATA + "loot_table/blocks/polished_cave_onyx"));
    }

    @Test void itemAndFullCubeShareTheApprovedFinish() throws Exception {
        String model = "realistic_worldgen:block/polished_cave_onyx";
        var variants = json(ART + "blockstates/polished_cave_onyx").getAsJsonObject("variants");
        assertEquals(1, variants.size());
        assertEquals(model, variants.getAsJsonObject("").get("model").getAsString());
        assertEquals(model, json(ART + "items/polished_cave_onyx").getAsJsonObject("model").get("model").getAsString());
        var cube = json(ART + "models/block/polished_cave_onyx");
        assertEquals("minecraft:block/cube_all", cube.get("parent").getAsString());
        assertEquals(model, cube.getAsJsonObject("textures").get("all").getAsString());
        assertEquals("Polished Cave Onyx", json(ART + "lang/en_us").get("block." + FINISH.replace(':', '.')).getAsString());
        byte[] tile = Files.readAllBytes(ROOT.resolve(ART + "textures/block/polished_cave_onyx.png"));
        assertEquals("b1c27e30b81b317d4bf1d4660f752efcce8e22df1267b98ea742487d599462ac",
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(tile)));
    }
}
