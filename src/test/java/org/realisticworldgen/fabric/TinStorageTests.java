package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.imageio.ImageIO;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TinStorageTests {
    private static final String BLOCK = "realistic_worldgen:tin_block";
    private static final String ART = "/assets/realistic_worldgen/";
    private static final String DATA = "/data/realistic_worldgen/";

    private static JsonObject read(String file) throws IOException {
        try (var in = TinStorageTests.class.getResourceAsStream(file + ".json")) {
            assertNotNull(in, file);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @Test void finishedMaterialsTeachOnlyTheirOwnRecipe() throws IOException {
        checkUnlock("building_blocks", "tin_block", "tin_ingot");
        checkUnlock("misc", "tin_ingot_from_tin_block", "tin_block");
    }

    private static void checkUnlock(String category, String name, String material) throws IOException {
        var data = read(DATA + "advancement/recipes/" + category + "/" + name);
        assertFalse(data.has("display"));
        var input = "realistic_worldgen:" + material;
        assertNull(SampleCatalog.family(Identifier.parse(input)));
        var has = data.getAsJsonObject("criteria").getAsJsonObject("has_" + material);
        assertEquals("minecraft:inventory_changed", has.get("trigger").getAsString());
        assertEquals(JsonParser.parseString("""
                {"items":[{"items":"%s"}]}
                """.formatted(input)), has.get("conditions"));
        assertEquals(1, data.getAsJsonArray("requirements").size());
        assertTrue(data.getAsJsonArray("requirements").get(0).getAsJsonArray().asList().stream()
                .anyMatch(key -> key.getAsString().equals("has_" + material)));
        assertEquals(JsonParser.parseString("""
                {"recipes":["realistic_worldgen:%s"]}
                """.formatted(name)), data.get("rewards"));
    }

    @Test void oneOpaqueTileForBuildingAndInventory() throws IOException {
        var model = "realistic_worldgen:block/tin_block";
        var states = read(ART + "blockstates/tin_block").getAsJsonObject("variants");
        assertEquals(1, states.size());
        assertEquals(model, states.getAsJsonObject("").get("model").getAsString());
        assertEquals(model, read(ART + "items/tin_block").getAsJsonObject("model").get("model").getAsString());
        var cube = read(ART + "models/block/tin_block");
        assertEquals("minecraft:block/cube_all", cube.get("parent").getAsString());
        assertEquals(model, cube.getAsJsonObject("textures").get("all").getAsString());
        assertEquals("Tin Block", read(ART + "lang/en_us").get("block.realistic_worldgen.tin_block").getAsString());
        assertNull(getClass().getResource(ART + "textures/item/tin_block.png"));
        var image = ImageIO.read(getClass().getResource(ART + "textures/block/tin_block.png"));
        assertEquals(16, image.getWidth());
        assertEquals(16, image.getHeight());
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) assertEquals(255, image.getRGB(x, y) >>> 24);
    }

    @Test void tinStorageTagsContainOnlyTheFullBlock() throws IOException {
        for (String kind : List.of("block", "item")) {
            var tin = read("/data/c/tags/" + kind + "/storage_blocks/tin");
            assertFalse(tin.get("replace").getAsBoolean());
            assertEquals(1, tin.getAsJsonArray("values").size());
            assertEquals(BLOCK, tin.getAsJsonArray("values").get(0).getAsString());
        }
    }
}
