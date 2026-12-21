package org.realisticworldgen.fabric;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class FlowerPotTests {
    private static final String MOD = "realistic_worldgen:";
    private static final Path ROOT = Path.of("src/main/resources");
    private static final String ART = "assets/realistic_worldgen/";

    private JsonObject json(String path) throws IOException {
        return JsonParser.parseString(Files.readString(ROOT.resolve(path + ".json"))).getAsJsonObject();
    }

    @Test void potsCoverTheFlowerTagAndFloweringShrubsWithoutAddingItems() throws IOException {
        var expected = new HashSet<String>();
        for (var value : json("data/minecraft/tags/block/flowers").getAsJsonArray("values"))
            expected.add(value.getAsString().replace(MOD, MOD + "potted_"));
        for (String name : List.of("heather", "erica", "protea", "flowering_lily_pad"))
            expected.add(MOD + "potted_" + name);
        var pots = json("data/minecraft/tags/block/flower_pots");
        assertFalse(pots.get("replace").getAsBoolean());
        var lang = json(ART + "lang/en_us");
        for (var value : pots.getAsJsonArray("values")) {
            assertTrue(expected.remove(value.getAsString()));
            String name = value.getAsString().substring(MOD.length());
            String plant = name.substring("potted_".length());
            assertTrue(lang.has("block.realistic_worldgen." + name));
            assertFalse(Files.exists(ROOT.resolve(ART + "items/" + name + ".json")));
            var pools = json("data/realistic_worldgen/loot_table/blocks/" + name).getAsJsonArray("pools");
            var wanted = new HashSet<>(Set.of("minecraft:flower_pot", MOD + plant));
            for (var entry : pools) {
                var pool = entry.getAsJsonObject();
                assertEquals(1, pool.get("rolls").getAsInt());
                assertEquals(1, pool.getAsJsonArray("entries").size());
                assertTrue(wanted.remove(pool.getAsJsonArray("entries").get(0)
                        .getAsJsonObject().get("name").getAsString()));
            }
            assertTrue(wanted.isEmpty());
        }
        assertTrue(expected.isEmpty(), expected::toString);
    }

    @Test void everyPotUsesExistingBloomArt() throws IOException {
        for (var value : json("data/minecraft/tags/block/flower_pots").getAsJsonArray("values")) {
            String name = value.getAsString().substring(MOD.length());
            var state = json(ART + "blockstates/" + name);
            boolean lily = name.equals("potted_flowering_lily_pad");
            JsonElement models;
            if (lily) {
                var parts = state.getAsJsonArray("multipart");
                assertEquals("minecraft:block/flower_pot", parts.get(0).getAsJsonObject()
                        .getAsJsonObject("apply").get("model").getAsString());
                models = parts.get(1).getAsJsonObject().get("apply");
            } else models = state.getAsJsonObject("variants").get("");
            int count = 0;
            for (var element : models.isJsonArray() ? models.getAsJsonArray().asList() : List.of(models)) {
                var path = element.getAsJsonObject().get("model").getAsString();
                var model = json(ART + "models/" + path.substring(MOD.length()));
                if (!lily) assertEquals("minecraft:block/flower_pot_cross", model.get("parent").getAsString());
                for (var texture : model.getAsJsonObject("textures").entrySet()) {
                    String file = texture.getValue().getAsString().substring(MOD.length());
                    assertTrue(Files.isRegularFile(ROOT.resolve(ART + "textures/" + file + ".png")), file);
                }
                count++;
            }
            assertEquals(switch (name) {
                case "potted_erica" -> 4;
                case "potted_heather", "potted_protea", "potted_fireweed" -> 1;
                default -> 2;
            }, count, name);
        }
    }
}
