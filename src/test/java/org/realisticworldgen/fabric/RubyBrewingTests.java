package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RubyBrewingTests {
    private static final Path ROOT = Path.of("src/main/resources");
    private static final Path DATA = ROOT.resolve("data/realistic_worldgen");
    private static final String BOOST = "realistic_worldgen:health_boost";

    private static void mix(String file, String bottle, String contents, String reagent, String result) throws IOException {
        var expected = JsonParser.parseString("""
                {
                  "type": "minecraft:brewing",
                  "input": {"item": "minecraft:%s", "potion_contents": {"potions": "%s"}},
                  "reagent": {"item": "%s"},
                  "output": {"id": "minecraft:%s", "components": {"minecraft:potion_contents": {"potion": "%s"}}}
                }
                """.formatted(bottle, contents, reagent, result, BOOST));
        var path = DATA.resolve("recipe/brewing/" + file + ".json");
        assertEquals(expected, JsonParser.parseString(Files.readString(path)), file);
    }

    @Test void threeAwkwardVesselsAndTwoConversionsOnly() throws IOException {
        assertEquals("ruby", SampleCatalog.family(Identifier.parse("realistic_worldgen:ruby")));
        for (String kind : List.of("potion", "splash_potion", "lingering_potion"))
            mix(kind + "_awkward_ruby", kind, "minecraft:awkward", "realistic_worldgen:ruby", kind);
        mix("potion_health_boost_gunpowder", "potion", BOOST, "minecraft:gunpowder", "splash_potion");
        mix("splash_potion_health_boost_dragon_breath", "splash_potion", BOOST, "minecraft:dragon_breath", "lingering_potion");
        try (var files = Files.list(DATA.resolve("recipe/brewing"))) {
            int matches = 0;
            for (var path : files.filter(p -> p.toString().endsWith(".json")).toList()) {
                String json = Files.readString(path);
                if (json.contains(BOOST) || json.contains("realistic_worldgen:ruby")) matches++;
            }
            assertEquals(5, matches, "Unexpected extra ruby or boost route");
        }
    }

    @Test void looseRubyFromMarbleOrPanningAndOreRetainedWithSilkTouch() throws IOException {
        var block = DATA.resolve("loot_table/blocks/marble_ruby_ore.json");
        var options = JsonParser.parseString(Files.readString(block)).getAsJsonObject()
                .getAsJsonArray("pools").get(0).getAsJsonObject().getAsJsonArray("entries").get(0)
                .getAsJsonObject().getAsJsonArray("children");
        assertEquals("minecraft:tool/can_silk_touch", options.get(0).getAsJsonObject().get("condition").getAsString());
        assertEquals("realistic_worldgen:marble_ruby_ore", options.get(0).getAsJsonObject().get("name").getAsString());
        assertEquals("realistic_worldgen:ruby", options.get(1).getAsJsonObject().get("name").getAsString());
        var pan = DATA.resolve("loot_table/pan/pan_ruby.json");
        assertEquals("realistic_worldgen:ruby", JsonParser.parseString(Files.readString(pan)).getAsJsonObject()
                .getAsJsonArray("pools").get(0).getAsJsonObject().getAsJsonArray("entries").get(0)
                .getAsJsonObject().get("name").getAsString());
    }

    @Test void finishedItemsDescribeOnlyTheEffect() throws IOException {
        var lang = JsonParser.parseString(Files.readString(ROOT.resolve("assets/realistic_worldgen/lang/en_us.json")))
                .getAsJsonObject();
        for (String item : List.of("potion", "splash_potion", "lingering_potion", "tipped_arrow")) {
            String label = lang.get("item.minecraft." + item + ".effect.realistic_worldgen.health_boost").getAsString();
            assertTrue(label.endsWith("of Health Boost"));
            assertFalse(label.toLowerCase(java.util.Locale.ROOT).contains("ruby"));
        }
        assertTrue(lang.get("tooltip.realistic_worldgen.ruby.brew").getAsString().contains("Awkward Potion"));
    }
}
