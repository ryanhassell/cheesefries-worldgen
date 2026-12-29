package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class JadeBrewingTests {
    private static final Path ROOT = Path.of("src/main/resources");
    private static final Path DATA = ROOT.resolve("data/realistic_worldgen");
    private static final String ANTIDOTE = "realistic_worldgen:antidote";

    private static void mix(String file, String bottle, String contents, String reagent, String result) throws IOException {
        var expected = JsonParser.parseString("""
                {
                  "type": "minecraft:brewing",
                  "input": {"item": "minecraft:%s", "potion_contents": {"potions": "%s"}},
                  "reagent": {"item": "%s"},
                  "output": {"id": "minecraft:%s", "components": {"minecraft:potion_contents": {"potion": "%s"}}}
                }
                """.formatted(bottle, contents, reagent, result, ANTIDOTE));
        var path = DATA.resolve("recipe/brewing/" + file + ".json");
        assertEquals(expected, JsonParser.parseString(Files.readString(path)), file);
    }

    @Test void threeAwkwardVesselsAndTwoConversionsOnly() throws IOException {
        assertEquals("jade", SampleCatalog.family(Identifier.parse("realistic_worldgen:jade")));
        for (String kind : List.of("potion", "splash_potion", "lingering_potion"))
            mix(kind + "_awkward_jade", kind, "minecraft:awkward", "realistic_worldgen:jade", kind);
        mix("potion_antidote_gunpowder", "potion", ANTIDOTE, "minecraft:gunpowder", "splash_potion");
        mix("splash_potion_antidote_dragon_breath", "splash_potion", ANTIDOTE, "minecraft:dragon_breath", "lingering_potion");
        try (var files = Files.list(DATA.resolve("recipe/brewing"))) {
            int matches = 0;
            for (var path : files.filter(p -> p.toString().endsWith(".json")).toList()) {
                String json = Files.readString(path);
                if (json.contains(ANTIDOTE) || json.contains("realistic_worldgen:jade")) matches++;
            }
            assertEquals(5, matches, "Unexpected extra jade or antidote route");
        }
    }

    @Test void looseJadeFromSerpentiniteAndOreRetainedWithSilkTouch() throws IOException {
        var block = DATA.resolve("loot_table/blocks/serpentinite_jade_ore.json");
        var options = JsonParser.parseString(Files.readString(block)).getAsJsonObject()
                .getAsJsonArray("pools").get(0).getAsJsonObject().getAsJsonArray("entries").get(0)
                .getAsJsonObject().getAsJsonArray("children");
        assertEquals("minecraft:tool/can_silk_touch", options.get(0).getAsJsonObject().get("condition").getAsString());
        assertEquals("realistic_worldgen:serpentinite_jade_ore", options.get(0).getAsJsonObject().get("name").getAsString());
        assertEquals("realistic_worldgen:jade", options.get(1).getAsJsonObject().get("name").getAsString());
        var hosts = JsonParser.parseString(Files.readString(DATA.resolve("tags/item/host_ores/jade.json")))
                .getAsJsonObject().getAsJsonArray("values");
        assertTrue(hosts.contains(new com.google.gson.JsonPrimitive("realistic_worldgen:serpentinite_jade_ore")));
        for (String process : List.of("blasting", "smelting")) {
            var recipe = DATA.resolve("recipe/jade_from_" + process + "_host_jade_ores.json");
            var data = JsonParser.parseString(Files.readString(recipe)).getAsJsonObject();
            assertEquals("#realistic_worldgen:host_ores/jade", data.get("ingredient").getAsString());
            assertEquals("realistic_worldgen:jade", data.getAsJsonObject("result").get("id").getAsString());
        }
    }

    @Test void finishedItemsDescribeOnlyTheEffect() throws IOException {
        var lang = JsonParser.parseString(Files.readString(ROOT.resolve("assets/realistic_worldgen/lang/en_us.json")))
                .getAsJsonObject();
        for (String item : List.of("potion", "splash_potion", "lingering_potion", "tipped_arrow")) {
            String label = lang.get("item.minecraft." + item + ".effect.realistic_worldgen.antidote").getAsString();
            assertTrue(label.endsWith("Antidote"));
            assertFalse(label.toLowerCase(java.util.Locale.ROOT).contains("jade"));
        }
        assertEquals("Antidote", lang.get("effect.realistic_worldgen.antidote").getAsString());
        assertFalse(lang.has("tooltip.realistic_worldgen.jade.brew"));
        var icon = javax.imageio.ImageIO.read(ROOT.resolve("assets/realistic_worldgen/textures/mob_effect/antidote.png").toFile());
        assertEquals(18, icon.getWidth());
        assertEquals(18, icon.getHeight());
        assertEquals(0, icon.getRGB(0, 0) >>> 24);
    }
}
