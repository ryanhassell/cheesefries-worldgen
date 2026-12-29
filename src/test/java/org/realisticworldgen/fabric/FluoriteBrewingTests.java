package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FluoriteBrewingTests {
    private static final Path RESOURCES = Path.of("src/main/resources");
    private static final Path DATA = RESOURCES.resolve("data/realistic_worldgen");

    private static void mix(String file, String bottle, String contents, String reagent, String result) throws IOException {
        var expected = JsonParser.parseString("""
                {
                  "type": "minecraft:brewing",
                  "input": {"item": "minecraft:%s", "potion_contents": {"potions": "%s"}},
                  "reagent": {"item": "%s"},
                  "output": {"id": "minecraft:%s", "components": {"minecraft:potion_contents": {"potion": "realistic_worldgen:glowing"}}}
                }
                """.formatted(bottle, contents, reagent, result));
        var path = DATA.resolve("recipe/brewing/" + file + ".json");
        assertEquals(expected, JsonParser.parseString(Files.readString(path)), file);
    }

    @Test void awkwardOnlyWithLooseFluoriteAndBothLaterConversions() throws IOException {
        assertEquals("fluorite", SampleCatalog.family(Identifier.parse("realistic_worldgen:fluorite")));
        for (String bottle : List.of("potion", "splash_potion", "lingering_potion"))
            mix(bottle + "_awkward_fluorite", bottle, "minecraft:awkward", "realistic_worldgen:fluorite", bottle);
        mix("potion_glowing_gunpowder", "potion", "realistic_worldgen:glowing", "minecraft:gunpowder", "splash_potion");
        mix("splash_potion_glowing_dragon_breath", "splash_potion", "realistic_worldgen:glowing",
                "minecraft:dragon_breath", "lingering_potion");
    }

    @Test void normalMiningSuppliesTheReagentWhileSilkTouchKeepsTheOre() throws IOException {
        for (String host : List.of("calcite", "granite", "limestone")) {
            String id = host + "_fluorite_ore";
            var file = DATA.resolve("loot_table/blocks/" + id + ".json");
            var pools = JsonParser.parseString(Files.readString(file)).getAsJsonObject().getAsJsonArray("pools");
            var drops = pools.get(0).getAsJsonObject().getAsJsonArray("entries").get(0).getAsJsonObject()
                    .getAsJsonArray("children");
            var silk = drops.get(0).getAsJsonObject();
            assertEquals("minecraft:tool/can_silk_touch", silk.get("condition").getAsString());
            assertEquals("realistic_worldgen:" + id, silk.get("name").getAsString());
            assertEquals("realistic_worldgen:fluorite", drops.get(1).getAsJsonObject().get("name").getAsString());
        }
    }

    @Test void effectNamesDoNotDiscloseTheReagent() throws IOException {
        var lang = JsonParser.parseString(Files.readString(RESOURCES.resolve("assets/realistic_worldgen/lang/en_us.json")))
                .getAsJsonObject();
        for (String item : List.of("potion", "splash_potion", "lingering_potion", "tipped_arrow")) {
            String text = lang.get("item.minecraft." + item + ".effect.realistic_worldgen.glowing").getAsString();
            assertTrue(text.endsWith("of Glowing"));
            assertFalse(text.toLowerCase(java.util.Locale.ROOT).contains("fluorite"));
        }
    }
}
