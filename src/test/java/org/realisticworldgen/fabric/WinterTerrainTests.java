package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WinterTerrainTests {
    private static final Path ASSETS = Path.of("src/main/resources/assets/realistic_worldgen");

    @Test void frozenCoastsAndOtherCavesStillHaveLocators() {
        assertNull(PlanetSites.kind("ice_caves"));
        assertNull(PlanetSites.byBiome("realistic_worldgen:ice_caves"));
        for (String id : List.of("glacier", "glacier_snout", "ice_shelf", "mercury_caves", "salt_caves")) {
            assertNotNull(PlanetSites.kind(id), id);
        }
    }

    @Test void weatherFrostHasItsOwnTextureAndNoCaveBlockDependency() throws IOException {
        var model = JsonParser.parseString(Files.readString(ASSETS.resolve("models/block/surface_frost.json")))
                .getAsJsonObject().getAsJsonObject("textures");
        for (String key : List.of("particle", "frost")) {
            assertEquals("realistic_worldgen:block/surface_frost", model.get(key).getAsString());
        }
        assertTrue(Files.isRegularFile(ASSETS.resolve("textures/block/surface_frost.png")));
        for (String id : List.of("icicle", "hoar_frost")) {
            assertFalse(Files.exists(ASSETS.resolve("blockstates/" + id + ".json")));
            assertFalse(Files.exists(ASSETS.resolve("items/" + id + ".json")));
        }
        assertFalse(Files.readString(ASSETS.resolve("sounds.json")).contains("ambient.ice_caves."));
    }
}
