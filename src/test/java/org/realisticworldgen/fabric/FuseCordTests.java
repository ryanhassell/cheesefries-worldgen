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

import static org.junit.jupiter.api.Assertions.*;

final class FuseCordTests {
    private static final String ID = "realistic_worldgen:fuse_cord";
    private static final String DATA = "/data/realistic_worldgen/";
    private static final String ART = "/assets/realistic_worldgen/";

    private static JsonObject read(String name) throws IOException {
        try (var in = FuseCordTests.class.getResourceAsStream(name + ".json")) {
            assertNotNull(in, name);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @Test void onlyTheRawIngredientIsAHiddenSpecimen() throws IOException {
        assertEquals("saltpeter", SampleCatalog.family(Identifier.parse("realistic_worldgen:saltpeter")));
        assertNull(SampleCatalog.family(Identifier.parse(ID)));
        var recipe = read(DATA + "recipe/fuse_cord");
        assertEquals("minecraft:crafting_shapeless", recipe.get("type").getAsString());
        assertFalse(recipe.get("show_notification").getAsBoolean());
        assertEquals(JsonParser.parseString("""
                ["realistic_worldgen:saltpeter","minecraft:redstone","minecraft:string","minecraft:string"]
                """), recipe.get("ingredients"));
        assertEquals(ID, recipe.getAsJsonObject("result").get("id").getAsString());
        assertEquals(4, recipe.getAsJsonObject("result").get("count").getAsInt());
    }

    @Test void recoverOnlyIntactCord() throws IOException {
        var pools = read(DATA + "loot_table/blocks/fuse_cord").getAsJsonArray("pools");
        assertEquals(1, pools.size());
        var pool = pools.get(0).getAsJsonObject();
        assertEquals(JsonParser.parseString("""
                {"type":"minecraft:match_block","blocks":"realistic_worldgen:fuse_cord","state":{"lit":"false"}}
                """), pool.get("condition"));
        assertEquals(1, pool.get("rolls").getAsInt());
        assertEquals(1, pool.getAsJsonArray("entries").size());
        assertEquals(ID, pool.getAsJsonArray("entries").get(0).getAsJsonObject().get("name").getAsString());
    }

    @Test void bothFinishesHaveOneKnotAndTheFourCorrectlyRotatedArms() throws IOException {
        var parts = read(ART + "blockstates/fuse_cord").getAsJsonArray("multipart");
        assertEquals(10, parts.size());
        var directions = List.of("north", "east", "south", "west");
        for (boolean lit : List.of(false, true)) {
            var file = "fuse_cord" + (lit ? "_lit" : "");
            var seen = new HashSet<String>();
            for (var part : parts) {
                var when = part.getAsJsonObject().getAsJsonObject("when");
                if (when.get("lit").getAsBoolean() != lit) continue;
                var apply = part.getAsJsonObject().getAsJsonObject("apply");
                var side = directions.stream().filter(when::has).findFirst().orElse("");
                assertTrue(seen.add(side));
                assertEquals(side.isEmpty() ? 1 : 2, when.size());
                if (!side.isEmpty()) {
                    assertTrue(when.get(side).getAsBoolean());
                    assertEquals(90 * directions.indexOf(side), apply.has("y") ? apply.get("y").getAsInt() : 0);
                }
                String name = file + (side.isEmpty() ? "" : "_arm");
                assertEquals("realistic_worldgen:block/" + name, apply.get("model").getAsString());
                var model = read(ART + "models/block/" + name);
                assertEquals("realistic_worldgen:block/" + file, model.getAsJsonObject("textures").get("cord").getAsString());
                var element = model.getAsJsonArray("elements").get(0).getAsJsonObject();
                assertEquals(JsonParser.parseString(side.isEmpty() ? "[4,0,4]" : "[6,0,0]"), element.get("from"));
                assertEquals(JsonParser.parseString(side.isEmpty() ? "[12,1,12]" : "[10,1,4]"), element.get("to"));
            }
            assertEquals(5, seen.size());
        }
    }
}
