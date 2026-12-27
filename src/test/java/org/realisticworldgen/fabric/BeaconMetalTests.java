package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BeaconMetalTests {
    private static final String ID = "realistic_worldgen:";

    // Vanilla and Worldgen contribute separate resources at the same path.
    private static Set<String> additions(String tag) throws IOException {
        var found = new HashSet<String>();
        var files = BeaconMetalTests.class.getClassLoader().getResources("data/minecraft/tags/" + tag + ".json");
        while (files.hasMoreElements()) {
            try (var reader = new InputStreamReader(files.nextElement().openStream(), StandardCharsets.UTF_8)) {
                var file = JsonParser.parseReader(reader).getAsJsonObject();
                for (var value : file.getAsJsonArray("values")) {
                    var id = value.isJsonObject() ? value.getAsJsonObject().get("id").getAsString() : value.getAsString();
                    if (!id.startsWith(ID) && !id.startsWith("#" + ID)) continue;
                    assertFalse(file.has("replace") && file.get("replace").getAsBoolean(), tag);
                    boolean optional = value.isJsonObject() && value.getAsJsonObject().has("required")
                            && !value.getAsJsonObject().get("required").getAsBoolean();
                    assertEquals(id.equals(ID + "freshwater_pearl"), optional, id);
                    assertTrue(found.add(id.substring(ID.length())), id);
                }
            }
        }
        return found;
    }

    @Test void everySilverStorageAgeCountsButStonecutShapesDoNot() throws IOException {
        // One silver block yields four cut cubes at the stonecutter.
        assertEquals(Set.of("silver_block", "film_silver_block", "black_silver_block",
                "waxed_silver_block", "waxed_film_silver_block", "waxed_black_silver_block"),
                additions("block/beacon_base_blocks"));
    }

    @Test void bothIngotsJoinTheExistingOptionalPearl() throws IOException {
        assertEquals(Set.of("silver_ingot", "platinum_ingot", "freshwater_pearl"),
                additions("item/beacon_payment_items"));
    }
}
