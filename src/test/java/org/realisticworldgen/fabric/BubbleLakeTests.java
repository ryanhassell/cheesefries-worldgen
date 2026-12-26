package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Biomes;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.BubbleTestPlanet;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

class BubbleLakeTests {
    @Test void seasonMustFreezeAndThawWithExposedIce() {
        assertTrue(BubbleLakes.seasonal(-3, 1, .55, 0));
        assertTrue(BubbleLakes.seasonal(1, -3, .8, 5));
        assertFalse(BubbleLakes.seasonal(-3, 1, .56, 4.99));
        assertFalse(BubbleLakes.seasonal(-2, 5, .3, 9));
        assertFalse(BubbleLakes.seasonal(-8, 0, .3, 9));
    }

    @Test void optInSplitsOnlyGenericLakeWaterAndConfirmsBothBiomeLookups() {
        // Shelf shaping moved the seasonal basin. Use its southwest probe at the new water level.
        checkLake(new PlanetModel(99L, config()), 3891, 105, -3380, 1);
    }

    @Test void originalBubbleLakeStillResolvesOnRecoveredTerrain() {
        checkLake(BubbleTestPlanet.original(99L, config()), 6016, 118, -5248, 2);
    }

    private static PlanetConfig config() {
        return new PlanetConfig(16384, 64, 8, .5, 1, .45, 63,
                PlanetConfig.Topology.BOUNDED, true, 1, 1.5);
    }

    private static void checkLake(PlanetModel m, int x, int y, int z, int sodaId) {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var ops = VanillaRegistries.createWorldLookup().createSerializationContext(JsonOps.INSTANCE);
        var codec = PlanetBiomeSource.CODEC.codec();
        // Use a marker independent of the optional Biomes jar.
        var json = JsonParser.parseString("""
                {"preset":"minecraft:overworld","bubble_lakes":"minecraft:the_end",
                 "moor_delta_claims":true,"malpais_claims":true}
                """).getAsJsonObject();
        var old = codec.parse(ops, json).getOrThrow();
        assertFalse(codec.encodeStart(ops, old.unboundCopy()).getOrThrow().getAsJsonObject().has("bubble_lake_claims"));
        json.addProperty("bubble_lake_claims", false);
        var off = codec.parse(ops, json).getOrThrow();
        json.addProperty("bubble_lake_claims", true);
        var encoded = codec.encodeStart(ops, codec.parse(ops, json).getOrThrow().unboundCopy()).getOrThrow();
        var on = codec.parse(ops, encoded).getOrThrow();
        assertTrue(on.bubbleLakeClaimsEnabled());
        assertEquals(List.copyOf(old.possibleBiomes()), List.copyOf(on.possibleBiomes()));
        json.remove("bubble_lakes");
        var missing = codec.parse(ops, json).getOrThrow();
        assertFalse(missing.bubbleLakeClaimsEnabled());

        for (var source : List.of(old, off, missing, on)) source.bind(m);
        for (var source : List.of(old, off, missing))
            assertTrue(source.getNoiseBiome(x >> 2, y >> 2, z >> 2, null).is(Biomes.RIVER));
        assertNull(m.derived(BubbleLakes.class));
        var manager = new BiomeManager(on.createResolver(null), BiomeManager.obfuscateSeed(m.seed));
        assertTrue(on.getNoiseBiome(x >> 2, y >> 2, z >> 2, null).is(Biomes.THE_END));
        assertTrue(manager.getBiome(x, y, z).is(Biomes.THE_END));
        assertFalse(on.getNoiseBiome(x >> 2, (y - 32) >> 2, z >> 2, null).is(Biomes.THE_END));
        assertFalse(on.getNoiseBiome(x >> 2, (y + 16) >> 2, z >> 2, null).is(Biomes.THE_END));
        var lakes = BubbleLakes.of(m);
        assertSame(m.derived(BubbleLakes.class), lakes);
        assertTrue(lakes.claims(m, m.column(x, z), x, z));
        // A soda lake, a warm deep lake and a shallow basin with locally deep water.
        assertEquals(sodaId, m.lakeAt(6784, -3968, m.column(6784, -3968).height()));
        assertTrue(m.sodaLakes().soda(sodaId));
        assertFalse(lakes.claims(m, m.column(6784, -3968), 6784, -3968));
        assertFalse(lakes.claims(m, m.column(2432, -1664), 2432, -1664));
        assertFalse(lakes.claims(m, m.column(-6784, 4992), -6784, 4992));

        var kind = PlanetSites.kind("bubble_lakes");
        assertSame(kind, PlanetSites.byBiome("realistic_worldgen:bubble_lakes"));
        kind = new PlanetSites.Kind(kind.id(), kind.label(), "minecraft:the_end", kind.ground(), kind.search());
        var local = new PlanetSites.Query(m, x + .5, z + .5, 1, 1, Long.MAX_VALUE);
        var search = kind.search();
        var disabled = search.find(local.checking(kind, old));
        assertTrue(disabled.hits().isEmpty());
        assertEquals(0, disabled.examined());
        var expired = new PlanetSites.Query(m, x, z, 1, 1, Long.MIN_VALUE);
        assertFalse(search.find(expired.checking(kind, on)).complete());
        var result = search.find(local.checking(kind, on));
        assertEquals(1, result.hits().size());
        assertEquals(0, result.hits().getFirst().distance());
        assertEquals(y, result.hits().getFirst().site().y());
        var rejected = new PlanetSites.Query(m, x, z, 10, 1, Long.MAX_VALUE, (a,b,c) -> false);
        assertTrue(search.find(rejected).sampledMiss());
    }
}
