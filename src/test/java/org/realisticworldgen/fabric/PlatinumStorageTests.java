package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PlatinumStorageTests {
    private static final String BLOCK = "realistic_worldgen:platinum_block";
    private static final String ART = "/assets/realistic_worldgen/";

    private static JsonObject read(String file) throws IOException {
        try (var in = PlatinumStorageTests.class.getResourceAsStream(file + ".json")) {
            assertNotNull(in, file);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @Test void oneOpaqueTileForBuildingAndInventory() throws IOException {
        var model = "realistic_worldgen:block/platinum_block";
        var states = read(ART + "blockstates/platinum_block").getAsJsonObject("variants");
        assertEquals(1, states.size());
        assertEquals(model, states.getAsJsonObject("").get("model").getAsString());
        assertEquals(model, read(ART + "items/platinum_block").getAsJsonObject("model").get("model").getAsString());
        var cube = read(ART + "models/block/platinum_block");
        assertEquals("minecraft:block/cube_all", cube.get("parent").getAsString());
        assertEquals(model, cube.getAsJsonObject("textures").get("all").getAsString());
        assertEquals("Platinum Block", read(ART + "lang/en_us").get("block.realistic_worldgen.platinum_block").getAsString());
        assertNull(getClass().getResource(ART + "textures/item/platinum_block.png"));
        var image = ImageIO.read(getClass().getResource(ART + "textures/block/platinum_block.png"));
        assertEquals(16, image.getWidth());
        assertEquals(16, image.getHeight());
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) assertEquals(255, image.getRGB(x, y) >>> 24);
    }

    @Test void platinumStorageTagsContainOnlyTheFullBlock() throws IOException {
        for (String kind : List.of("block", "item")) {
            var platinum = read("/data/c/tags/" + kind + "/storage_blocks/platinum");
            assertFalse(platinum.get("replace").getAsBoolean());
            assertEquals(1, platinum.getAsJsonArray("values").size());
            assertEquals(BLOCK, platinum.getAsJsonArray("values").get(0).getAsString());
        }
    }
}
