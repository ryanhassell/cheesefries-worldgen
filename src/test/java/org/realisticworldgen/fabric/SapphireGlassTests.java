package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SapphireGlassTests {
    private static final Path ROOT = Path.of("src/main/resources");
    private static final String DATA = "data/realistic_worldgen/";
    private static final String ASSET = "assets/realistic_worldgen/";
    private static final String ID = "realistic_worldgen:sapphire_glass";

    private static JsonObject read(String name) throws IOException {
        return JsonParser.parseString(Files.readString(ROOT.resolve(name + ".json"))).getAsJsonObject();
    }

    @Test void onlyTheLooseSampleBelongsInTheGlassRing() throws IOException {
        assertEquals("sapphire", SampleCatalog.family(Identifier.parse("realistic_worldgen:sapphire")));
        assertNull(SampleCatalog.family(Identifier.parse(ID)));
        assertEquals(JsonParser.parseString("""
                {
                  "type":"minecraft:crafting_shaped", "category":"building",
                  "key":{"G":"minecraft:glass","S":"realistic_worldgen:sapphire"},
                  "pattern":["GGG","GSG","GGG"],
                  "result":{"id":"realistic_worldgen:sapphire_glass","count":8}
                }
                """), read(DATA + "recipe/sapphire_glass"));
        assertFalse(Files.exists(ROOT.resolve(DATA + "advancement/recipes/building_blocks/sapphire_glass.json")));
    }

    @Test void silkReturnsOnlyTheFinishedWindowAndEruptionsRespectIt() throws IOException {
        var pools = read(DATA + "loot_table/blocks/sapphire_glass").getAsJsonArray("pools");
        assertEquals(JsonParser.parseString("""
                [{"condition":"minecraft:tool/can_silk_touch","rolls":1,
                  "entries":[{"type":"minecraft:item","name":"realistic_worldgen:sapphire_glass"}]}]
                """), pools);
        for (var tag : new String[]{DATA + "tags/block/player_built", "data/minecraft/tags/block/blocks_motion_no_leaves"}) {
            var data = read(tag);
            assertFalse(data.get("replace").getAsBoolean());
            assertTrue(data.getAsJsonArray("values").contains(new com.google.gson.JsonPrimitive(ID)));
        }
    }

    @Test void inventoryAndPlacedGlassShareTheClearFace() throws IOException {
        var model = "realistic_worldgen:block/sapphire_glass";
        assertEquals(model, read(ASSET + "items/sapphire_glass").getAsJsonObject("model").get("model").getAsString());
        assertEquals(model, read(ASSET + "blockstates/sapphire_glass").getAsJsonObject("variants")
                .getAsJsonObject("").get("model").getAsString());
        var cube = read(ASSET + "models/block/sapphire_glass");
        assertEquals("minecraft:block/cube_all", cube.get("parent").getAsString());
        assertEquals(model, cube.getAsJsonObject("textures").get("all").getAsString());
        var face = ImageIO.read(ROOT.resolve(ASSET + "textures/block/sapphire_glass.png").toFile());
        assertEquals(16, face.getWidth());
        assertEquals(16, face.getHeight());
        for (int y = 3; y < 13; y++) for (int x = 3; x < 13; x++) assertEquals(0, face.getRGB(x, y) >>> 24);
    }
}
