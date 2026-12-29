package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class UraniniteGlassTests {
    private static final String ORE = "realistic_worldgen:granite_uranium_ore";

    private static JsonObject data(String path) throws IOException {
        return JsonParser.parseString(Files.readString(
                Path.of("src/main/resources/data/realistic_worldgen", path + ".json"))).getAsJsonObject();
    }

    @Test void intactUraniniteIsTheOnlyRequiredContact() throws IOException {
        var tag = data("tags/block/pitchblende");
        assertFalse(tag.has("replace") && tag.get("replace").getAsBoolean());
        var values = tag.getAsJsonArray("values");
        assertEquals(2, values.size());
        assertTrue(values.asList().stream().anyMatch(v -> v.isJsonPrimitive() && ORE.equals(v.getAsString())));
        var wall = values.asList().stream().filter(v -> v.isJsonObject()).findFirst().orElseThrow().getAsJsonObject();
        assertEquals("realistic_worldgen:pitchblende", wall.get("id").getAsString());
        assertFalse(wall.get("required").getAsBoolean());
    }

    @Test void silkKeepsTheContactWhileOrdinaryDropsPayForGlass() throws IOException {
        var children = data("loot_table/blocks/granite_uranium_ore").getAsJsonArray("pools").get(0).getAsJsonObject()
                .getAsJsonArray("entries").get(0).getAsJsonObject().getAsJsonArray("children");
        assertEquals("minecraft:tool/can_silk_touch", children.get(0).getAsJsonObject().get("condition").getAsString());
        assertEquals(ORE, children.get(0).getAsJsonObject().get("name").getAsString());
        var glass = data("recipe/uranium_glass");
        assertEquals("realistic_worldgen:raw_uranium", children.get(1).getAsJsonObject().get("name").getAsString());
        assertEquals("realistic_worldgen:raw_uranium", glass.getAsJsonObject("key").get("U").getAsString());
        assertEquals("minecraft:glass", glass.getAsJsonObject("key").get("G").getAsString());
        assertEquals(JsonParser.parseString("[\"GGG\",\"GUG\",\"GGG\"]"), glass.get("pattern"));
        assertEquals("realistic_worldgen:uranium_glass", glass.getAsJsonObject("result").get("id").getAsString());
        assertEquals(8, glass.getAsJsonObject("result").get("count").getAsInt());
        var pane = data("recipe/uranium_glass_pane");
        assertEquals("realistic_worldgen:uranium_glass", pane.getAsJsonObject("key").get("G").getAsString());
        assertEquals(JsonParser.parseString("[\"GGG\",\"GGG\"]"), pane.get("pattern"));
        assertEquals("realistic_worldgen:uranium_glass_pane", pane.getAsJsonObject("result").get("id").getAsString());
        assertEquals(16, pane.getAsJsonObject("result").get("count").getAsInt());
    }

    @Test void aPositiveFieldVetoesOnlyContactAndUnconnectedGlassSkipsTheField() {
        assertTrue(UraniumGlassRules.excited(0, false, () -> 0, () -> 0, true, () -> 0));
        assertFalse(UraniumGlassRules.excited(0, false, () -> 0, () -> 0, true, () -> Double.MIN_VALUE));
        assertFalse(UraniumGlassRules.excited(0, false, () -> 0, () -> 0, false, () -> fail("field lookup")));
        assertTrue(UraniumGlassRules.excited(15, true, () -> 0, () -> 0, true, () -> 1));
        assertTrue(UraniumGlassRules.excited(0, false, () -> 0, () -> UraniumGlassRules.RADON_MIN, true, () -> 1));
    }
}
