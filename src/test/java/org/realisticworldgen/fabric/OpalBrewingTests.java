package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OpalBrewingTests {
    private static final Path BREWS = Path.of("src/main/resources/data/realistic_worldgen/recipe/brewing");

    private static void mix(String file, String bottle, String contents, String reagent, String result) throws IOException {
        JsonObject actual = JsonParser.parseString(Files.readString(BREWS.resolve(file + ".json"))).getAsJsonObject();
        var expected = JsonParser.parseString("""
                {
                  "type": "minecraft:brewing",
                  "input": {"item": "minecraft:%s", "potion_contents": {"potions": "minecraft:%s"}},
                  "reagent": {"item": "%s"},
                  "output": {"id": "minecraft:%s", "components": {"minecraft:potion_contents": {"potion": "minecraft:luck"}}}
                }
                """.formatted(bottle, contents, reagent, result));
        assertEquals(expected, actual, file);
    }

    @Test void onlyLooseOpalOnAwkwardKeepsAllThreeBottleKinds() throws IOException {
        assertEquals("opal", SampleCatalog.family(Identifier.parse("realistic_worldgen:opal")));
        for (String bottle : List.of("potion", "splash_potion", "lingering_potion"))
            mix(bottle + "_awkward_opal", bottle, "awkward", "realistic_worldgen:opal", bottle);
    }

    @Test void throwingAndLingeringAlsoWorkAfterTheGem() throws IOException {
        mix("potion_luck_gunpowder", "potion", "luck", "minecraft:gunpowder", "splash_potion");
        mix("splash_potion_luck_dragon_breath", "splash_potion", "luck", "minecraft:dragon_breath", "lingering_potion");
    }
}
