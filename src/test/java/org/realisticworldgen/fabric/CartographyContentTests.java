package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CartographyContentTests {
    private static JsonObject read(String file) throws IOException {
        return JsonParser.parseString(Files.readString(Path.of("src/main/resources", file + ".json"))).getAsJsonObject();
    }

    @ParameterizedTest @ValueSource(strings = {"atlas", "globe"})
    void emptyMapUnlocksTheMatchingToolAndModel(String name) throws IOException {
        String id = "realistic_worldgen:" + name;
        String data = "data/realistic_worldgen/";
        var unlock = read(data + "advancement/recipes/tools/" + name);
        var map = unlock.getAsJsonObject("criteria").getAsJsonObject("has_map")
                .getAsJsonObject("conditions").getAsJsonArray("items").get(0).getAsJsonObject();
        assertEquals("minecraft:map", map.get("items").getAsString());
        assertEquals(id, unlock.getAsJsonObject("rewards").getAsJsonArray("recipes").get(0).getAsString());
        assertEquals(id, read(data + "recipe/" + name).getAsJsonObject("result").get("id").getAsString());

        String assets = "assets/realistic_worldgen/";
        String model = "realistic_worldgen:item/" + name;
        assertEquals(model, read(assets + "items/" + name).getAsJsonObject("model").get("model").getAsString());
        assertEquals(model, read(assets + "models/item/" + name).getAsJsonObject("textures").get("layer0").getAsString());
    }
}
