package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PeridotiteLiftTests {
    private static final String ROCK = "realistic_worldgen:peridotite";

    private static JsonObject read(String path) throws IOException {
        var json = Path.of("src/main/resources/data").resolve(path + ".json");
        return JsonParser.parseString(Files.readString(json)).getAsJsonObject();
    }

    @Test void onlyPlainRockJoinsTheVentAndVanillaSourcesStayEnabled() throws IOException {
        var tag = read("minecraft/tags/block/enables_bubble_column_push_up");
        assertFalse(tag.get("replace").getAsBoolean());
        var values = tag.getAsJsonArray("values").asList().stream().map(v -> v.getAsString()).sorted().toList();
        assertEquals(List.of(ROCK, "realistic_worldgen:spring_vent"), values);
    }

    @Test void pickaxeRecoversOneReusableBase() throws IOException {
        var picks = read("minecraft/tags/block/mineable/pickaxe").getAsJsonArray("values");
        assertTrue(picks.asList().stream().anyMatch(v -> v.isJsonPrimitive() && ROCK.equals(v.getAsString())));
        var loot = read("realistic_worldgen/loot_table/blocks/peridotite");
        var pools = loot.getAsJsonArray("pools");
        assertEquals(1, pools.size());
        var pool = pools.get(0).getAsJsonObject();
        assertEquals(1, pool.get("rolls").getAsInt());
        assertFalse(loot.has("functions") || pool.has("functions") || pool.has("bonus_rolls"));
        var entries = pool.getAsJsonArray("entries");
        assertEquals(1, entries.size());
        assertEquals(ROCK, entries.get(0).getAsJsonObject().get("name").getAsString());
        assertFalse(entries.get(0).getAsJsonObject().has("functions"));
    }
}
