package org.realisticworldgen.fabric;

import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

class OasisPondBiomeTests {
    @Test void elevatedPondKeepsItsNamedBiomeAtFishDepth() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var registries = VanillaRegistries.createWorldLookup();
        var preset = registries.lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
                .getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD);
        var delegate = MultiNoiseBiomeSource.createFromPreset(preset);
        // Use a distinctive holder without requiring the optional Biomes mod in Worldgen tests.
        var marker = registries.lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.THE_END);
        var named = new PlanetBiomeSource(delegate, List.of(), Map.of(PlanetBiomeSource.Named.OASIS, marker));
        var plain = new PlanetBiomeSource(delegate, List.of());
        var planet = new PlanetModel(847L, PlanetConfig.Size.SMALL.config());
        named.bind(planet);
        plain.bind(planet);
        int x = QuartPos.fromBlock(-5462), z = QuartPos.fromBlock(-4205);
        int surface = planet.oases().pond(x * 4 + 2, z * 4 + 2);
        assertEquals(90, surface);
        int y = QuartPos.fromBlock(surface - 1);
        assertTrue(plain.getNoiseBiome(x, y, z, null).is(Biomes.RIVER));
        assertSame(marker, named.getNoiseBiome(x, y, z, null));
        assertNotSame(marker, named.getNoiseBiome(x, y - 6, z, null));
    }
}
