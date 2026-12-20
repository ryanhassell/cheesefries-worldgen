package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IceCaveOreTests {
    @Test void vanillaIceCavesKeepTheirDecorationsAndUsePlanetDeposits() throws IOException {
        var features = new HashSet<String>();
        try (var in = getClass().getResourceAsStream("/data/minecraft/worldgen/biome/ice_caves.json")) {
            assertNotNull(in);
            var biome = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var step : biome.getAsJsonArray("features"))
                for (var feature : step.getAsJsonArray()) features.add(feature.getAsString());
        }
        var excluded = new HashSet<String>();
        for (String id : features)
            if (OreFeatureFilter.vanillaOre(Identifier.parse(id))) excluded.add(id);
        assertEquals(21, excluded.stream().filter(id -> id.startsWith("minecraft:ice_cave_ore_")).count());
        assertTrue(excluded.contains("minecraft:ore_tuff"));
        assertEquals(22, excluded.size());
        features.removeAll(excluded);
        assertTrue(features.containsAll(Set.of("minecraft:ice_crystals","minecraft:large_icicle",
                "minecraft:icicle_cluster","minecraft:snow_layers","minecraft:ice_crevasse")));
    }

    @Test void otherNamespacesAndUnrelatedVanillaFeaturesStayOutOfTheFilter() {
        assertFalse(OreFeatureFilter.vanillaOre(Identifier.parse("another_mod:ice_cave_ore_coal_upper")));
        assertFalse(OreFeatureFilter.vanillaOre(Identifier.parse("minecraft:ice_cave_bands")));
        assertTrue(OreFeatureFilter.vanillaOre(Identifier.parse("minecraft:fossil_lower")));
    }
}
