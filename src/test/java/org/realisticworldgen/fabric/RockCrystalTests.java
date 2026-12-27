package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class RockCrystalTests {
    private static final Path ART = Path.of("src/main/resources/assets/realistic_worldgen");

    private static JsonObject read(String path) throws IOException {
        return JsonParser.parseString(Files.readString(ART.resolve(path + ".json"))).getAsJsonObject();
    }

    @Test void itemModelsUseTheFrozenCrystalArt() throws Exception {
        var textures = Map.of("rock_crystal_cluster", "block/rock_crystal_cluster",
                "rock_crystal_shard", "item/rock_crystal_shard_a");
        var pins = Map.of("rock_crystal_cluster", "1979ade4c5ce09543cca5af16b52e996953b6f20b1cafc68b58c7032be92553a",
                "rock_crystal_shard", "39284691e12f54d62a4b1ef18ba4744cc31f67574e8185a7482548c754b68776");
        for (var id : textures.keySet()) {
            assertEquals("realistic_worldgen:item/" + id, read("items/" + id).getAsJsonObject("model").get("model").getAsString());
            var model = read("models/item/" + id);
            assertEquals("minecraft:item/generated", model.get("parent").getAsString());
            assertEquals("realistic_worldgen:" + textures.get(id), model.getAsJsonObject("textures").get("layer0").getAsString());
            var bytes = Files.readAllBytes(ART.resolve("textures/" + textures.get(id) + ".png"));
            assertEquals(pins.get(id), HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)), id);
        }
    }

    @Test void crossPointsAwayFromEverySupportInAirAndWater() throws IOException {
        var model = read("models/block/rock_crystal_cluster");
        assertEquals("minecraft:block/cross", model.get("parent").getAsString());
        String cross = "realistic_worldgen:block/rock_crystal_cluster";
        assertEquals(cross, model.getAsJsonObject("textures").get("cross").getAsString());
        var states = read("blockstates/rock_crystal_cluster").getAsJsonObject("variants");
        assertEquals(6, states.size());
        var pitch = Map.of("up", 0, "down", 180);
        var yaw = Map.of("east", 90, "south", 180, "west", 270);
        for (var face : new String[]{"up", "down", "north", "east", "south", "west"}) {
            var state = states.getAsJsonObject("facing=" + face);
            assertEquals(cross, state.get("model").getAsString());
            assertEquals(pitch.getOrDefault(face, 90).intValue(), state.has("x") ? state.get("x").getAsInt() : 0);
            assertEquals(yaw.getOrDefault(face, 0).intValue(), state.has("y") ? state.get("y").getAsInt() : 0);
        }
    }
}
