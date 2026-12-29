package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.ageing.AgeShape;
import org.realisticworldgen.fabric.ageing.AgeingMetals;

import static org.junit.jupiter.api.Assertions.*;

class MetalFinishUnlockTests {
    private static final String ID = "realistic_worldgen:";

    private static void expect(String input, String... names) throws IOException {
        String file = "/data/realistic_worldgen/advancement/recipes/building_blocks/" + input + "_finishes.json";
        try (var in = MetalFinishUnlockTests.class.getResourceAsStream(file)) {
            assertNotNull(in, file);
            var grant = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals("minecraft:recipes/root", grant.get("parent").getAsString());
            assertFalse(grant.has("display"));
            assertNull(SampleCatalog.family(Identifier.parse(ID + input)), input);
            assertEquals(JsonParser.parseString("""
                    {"has_piece":{"trigger":"minecraft:inventory_changed","conditions":{"items":[{"items":"%s"}]}}}
                    """.formatted(ID + input)), grant.get("criteria"));
            var rewards = grant.getAsJsonObject("rewards");
            assertEquals(1, rewards.size());
            var ids = new HashSet<String>();
            for (var recipe : rewards.getAsJsonArray("recipes"))
                assertTrue(ids.add(recipe.getAsString()), "Duplicate recipe in " + input);
            assertEquals(names.length, ids.size(), input);
            for (String name : names) {
                assertTrue(ids.contains(ID + name), input + " missing " + name);
                assertNotNull(MetalFinishUnlockTests.class.getResource("/data/realistic_worldgen/recipe/" + name + ".json"), name);
            }
        }
    }

    @Test void onlyCutsOfTheCollectedFinishFromFullBlocks() throws IOException {
        for (var metal : List.of(AgeingMetals.BRONZE, AgeingMetals.SILVER)) {
            for (int stage = 0; stage < metal.stageCount(); stage++) {
                for (boolean sealed : new boolean[]{false, true}) {
                    var full = metal.blockName(stage, AgeShape.BLOCK, sealed);
                    var cut = metal.blockName(stage, AgeShape.CUT, sealed);
                    var from = "_from_" + full + "_stonecutting";
                    expect(full, cut, cut + from, cut + "_slab" + from, cut + "_stairs" + from);
                }
            }
        }
    }

    @Test void preservePatinaAndOfferHoneycombOnlyForTheUnwaxedPiece() throws IOException {
        for (var metal : List.of(AgeingMetals.BRONZE, AgeingMetals.SILVER)) {
            for (int stage = 0; stage < metal.stageCount(); stage++) {
                var cut = metal.blockName(stage, AgeShape.CUT, false);
                var from = "_from_" + cut + "_stonecutting";
                expect(cut, cut + "_slab", cut + "_stairs", cut + "_slab" + from, cut + "_stairs" + from,
                        "waxed_" + cut + "_from_honeycomb");
                var waxed = metal.blockName(stage, AgeShape.CUT, true);
                var sealedFrom = "_from_" + waxed + "_stonecutting";
                expect(waxed, waxed + "_slab", waxed + "_stairs",
                        waxed + "_slab" + sealedFrom, waxed + "_stairs" + sealedFrom);
                for (var shape : List.of(AgeShape.SLAB, AgeShape.STAIRS)) {
                    var piece = metal.blockName(stage, shape, false);
                    expect(piece, "waxed_" + piece + "_from_honeycomb");
                }
            }
        }
    }
}
