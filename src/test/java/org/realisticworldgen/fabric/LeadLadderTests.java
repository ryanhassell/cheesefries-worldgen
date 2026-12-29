package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.ageing.AgeShape;
import org.realisticworldgen.fabric.ageing.AgeRule;
import org.realisticworldgen.fabric.ageing.AgeingMetals;

import static org.junit.jupiter.api.Assertions.*;

final class LeadLadderTests {
    private static final String ID = "realistic_worldgen:";

    private static JsonObject data(String path) throws IOException {
        try (var in = LeadLadderTests.class.getResourceAsStream("/data/realistic_worldgen/" + path + ".json")) {
            assertNotNull(in, path);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @Test void storageIsReversibleFromFinishedMaterialOnly() throws IOException {
        for (var pair : List.of("building_blocks/lead_block", "misc/lead_ingot_from_lead_block")) {
            boolean pack = pair.startsWith("building_blocks/");
            var name = pair.substring(pair.indexOf('/') + 1);
            var input = pack ? "lead_ingot" : "lead_block";
            assertNull(SampleCatalog.family(Identifier.parse(ID + input)));
            var unlock = data("advancement/recipes/" + pair);
            assertFalse(unlock.has("display"));
            var has = unlock.getAsJsonObject("criteria").getAsJsonObject("has_" + input);
            assertEquals("minecraft:inventory_changed", has.get("trigger").getAsString());
            assertEquals(JsonParser.parseString("""
                    {"items":[{"items":"%s"}]}
                    """.formatted(ID + input)), has.get("conditions"));
            assertEquals(ID + name, unlock.getAsJsonObject("rewards").getAsJsonArray("recipes").get(0).getAsString());
        }
        var pack = data("recipe/lead_block");
        assertEquals(JsonParser.parseString("[\"###\",\"###\",\"###\"]"), pack.get("pattern"));
        assertEquals(ID + "lead_ingot", pack.getAsJsonObject("key").get("#").getAsString());
        assertEquals(JsonParser.parseString("{\"id\":\"realistic_worldgen:lead_block\"}"), pack.get("result"));
        var unpack = data("recipe/lead_ingot_from_lead_block");
        assertEquals(JsonParser.parseString("[\"realistic_worldgen:lead_block\"]"), unpack.get("ingredients"));
        assertEquals(ID + "lead_ingot", unpack.getAsJsonObject("result").get("id").getAsString());
        assertEquals(9, unpack.getAsJsonObject("result").get("count").getAsInt());
    }

    @Test void threeIndependentAgesAndTwentyFourExactFinishes() throws IOException {
        var metal = AgeingMetals.LEAD;
        assertEquals(AgeRule.VANILLA, metal.rule());
        assertTrue(metal.saltable());
        assertEquals(3, metal.stageCount());
        assertNotEquals(AgeingMetals.BRONZE.stageClass(), metal.stageClass());
        var tag = data("tags/block/lead_ladder").getAsJsonArray("values");
        var ids = new HashSet<String>();
        for (var value : tag) assertTrue(ids.add(value.getAsString()));
        for (int stage = 0; stage < 3; stage++) {
            var full = metal.blockName(stage, AgeShape.BLOCK, false);
            var wax = data("recipe/waxed_" + full + "_from_honeycomb");
            assertEquals(JsonParser.parseString("[\"" + ID + full + "\",\"minecraft:honeycomb\"]"), wax.get("ingredients"));
            assertEquals(ID + "waxed_" + full, wax.getAsJsonObject("result").get("id").getAsString());
            for (boolean sealed : new boolean[]{false, true}) {
                var source = metal.blockName(stage, AgeShape.BLOCK, sealed);
                for (var shape : AgeShape.values()) {
                    var name = metal.blockName(stage, shape, sealed);
                    assertTrue(ids.remove(ID + name), name);
                    var drop = data("loot_table/blocks/" + name).getAsJsonArray("pools").get(0).getAsJsonObject()
                            .getAsJsonArray("entries").get(0).getAsJsonObject();
                    assertEquals(ID + name, drop.get("name").getAsString());
                    if (shape == AgeShape.BLOCK) continue;
                    var recipe = data("recipe/" + name + "_from_" + source + "_stonecutting");
                    assertEquals(ID + source, recipe.get("ingredient").getAsString());
                    assertEquals(ID + name, recipe.getAsJsonObject("result").get("id").getAsString());
                    assertEquals(shape == AgeShape.SLAB ? 8 : 4, recipe.getAsJsonObject("result").get("count").getAsInt());
                }
            }
        }
        assertTrue(ids.isEmpty());
    }
}
