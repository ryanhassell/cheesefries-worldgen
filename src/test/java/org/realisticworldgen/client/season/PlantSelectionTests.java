package org.realisticworldgen.client.season;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlantSelectionTests {
    private static final String ROOT = "/assets/realistic_worldgen/";

    @Test void oldAndNewPadsUseTheSameOpenFlowers() throws IOException {
        try (var input = getClass().getResourceAsStream(ROOT + "blockstates/flowering_lily_pad.json")) {
            assertNotNull(input);
            var variants = JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8))
                    .getAsJsonObject().getAsJsonObject("variants");
            for (var pink : new boolean[]{false, true}) {
                var open = variants.getAsJsonArray("open=true,pink=" + pink);
                assertEquals(open, variants.getAsJsonArray("open=false,pink=" + pink));
                assertEquals(4, open.size());
                for (var rotation : open) {
                    assertEquals("realistic_worldgen:block/flowering_lily_pad" + (pink ? "_pink" : ""),
                            rotation.getAsJsonObject().get("model").getAsString());
                }
            }
        }
    }

    @Test void onlyLeafOverridesRemain() {
        for (var name : new String[]{"leaf_poplar_yellow", "leaf_birch_lit"})
            assertNotNull(getClass().getResource(ROOT + "models/block/season/" + name + ".json"));
        for (var name : new String[]{"poppy_bud", "allium_seed", "sunflower_dormant_top", "pink_petals_dormant_1"})
            assertNull(getClass().getResource(ROOT + "models/block/season/" + name + ".json"));
        assertNull(getClass().getResource(ROOT + "textures/block/water_lily_bud_pink.png"));
    }
}
