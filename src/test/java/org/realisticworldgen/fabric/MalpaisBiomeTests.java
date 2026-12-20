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
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Volcanoes;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.Volcanoes.Kind;
import static org.realisticworldgen.planet.Volcanoes.Part;

class MalpaisBiomeTests {
    @Test void plainRequiresBasaltAndExcludesTheConeAndFlank() {
        assertTrue(Malpais.plain(Part.FIELD, Kind.FIELD, 0, .05));
        assertFalse(Malpais.plain(Part.FIELD, Kind.FIELD, 0, .45));
        assertTrue(Malpais.plain(Part.LOBE, Kind.SHIELD, 1.02, .08));
        assertFalse(Malpais.plain(Part.LOBE, Kind.SHIELD, .99, .08));
        assertFalse(Malpais.plain(Part.LOBE, Kind.STRATO, 1.02, .08));
        for (var part : Part.values()) if (part != Part.LOBE)
            assertFalse(Malpais.plain(part, Kind.SHIELD, 1.02, .08));
        var rock = Volcanoes.Cover.PAHOEHOE;
        assertTrue(Malpais.youngBasalt(new Volcanoes.Ground(rock, rock, 4, 0, .79, 1L)));
        assertFalse(Malpais.youngBasalt(new Volcanoes.Ground(rock, rock, 4, 0, .8, 1L)));
        assertFalse(Malpais.youngBasalt(new Volcanoes.Ground(Volcanoes.Cover.ANDESITE, rock, 4, 0, .2, 1L)));
        assertFalse(Malpais.youngBasalt(null));
        assertTrue(Malpais.gentle(-.95, .1));
        assertFalse(Malpais.gentle(.96, 0));
        assertFalse(Malpais.gentle(0, -.96));
    }

    @Test void realFieldOptInSurvivesCodecAndCopyWithoutChangingOldOrUnrelatedQuarts() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var ops = VanillaRegistries.createWorldLookup().createSerializationContext(JsonOps.INSTANCE);
        var codec = PlanetBiomeSource.CODEC.codec();
        // Vanilla markers keep this independent of the optional Biomes pack.
        var json = JsonParser.parseString("""
                {"preset":"minecraft:overworld","volcano":"minecraft:the_end",
                 "malpais":"minecraft:end_barrens","moor_delta_claims":true}
                """).getAsJsonObject();
        var old = codec.parse(ops, json).getOrThrow();
        assertFalse(codec.encodeStart(ops, old.unboundCopy()).getOrThrow().getAsJsonObject().has("malpais_claims"));
        json.addProperty("malpais_claims", false);
        var off = codec.parse(ops, json).getOrThrow();
        json.addProperty("malpais_claims", true);
        var encoded = codec.encodeStart(ops, codec.parse(ops, json).getOrThrow().unboundCopy()).getOrThrow();
        var on = codec.parse(ops, encoded).getOrThrow();
        assertTrue(on.moorDeltaClaimsEnabled());
        assertTrue(on.malpaisClaimsEnabled());
        assertEquals(List.copyOf(old.possibleBiomes()), List.copyOf(on.possibleBiomes()));
        json.remove("malpais");
        var missing = codec.parse(ops, json).getOrThrow();
        json.remove("volcano");
        json.addProperty("malpais", "minecraft:end_barrens");
        assertFalse(codec.parse(ops, json).getOrThrow().malpaisClaimsEnabled());

        // 1,024 coarse cells, with an actual rift field, cone and shore. No chunks.
        var m = new PlanetModel(42L, new PlanetConfig(16384, 32, 8, .5, 1, .45, 63, PlanetConfig.Topology.BOUNDED, true));
        for (var source : List.of(old, off, missing, on)) source.bind(m);
        int x = -4382, y = 139, z = 3698;
        assertEquals(Part.FIELD, m.volcanoes.place(x, z).part());
        assertEquals(Volcanoes.Cover.AA, m.volcanoes.ground(x, z).top());
        for (var source : List.of(old, off, missing))
            assertTrue(source.getNoiseBiome(x >> 2, y >> 2, z >> 2, null).is(Biomes.THE_END));
        var manager = new BiomeManager(on.createResolver(null), BiomeManager.obfuscateSeed(m.seed));
        assertTrue(on.getNoiseBiome(x >> 2, y >> 2, z >> 2, null).is(Biomes.END_BARRENS));
        assertTrue(manager.getBiome(x, y, z).is(Biomes.END_BARRENS));
        assertTrue(manager.getBiome(326, 209, 4962).is(Biomes.END_BARRENS));
        assertNull(on.volcanoBiome(m, x >> 2, (y - 16) >> 2, z >> 2));
        assertNull(on.volcanoBiome(m, x >> 2, (y + 56) >> 2, z >> 2));
        assertEquals(Part.CONE, m.volcanoes.place(-3462, -4666).part());
        assertTrue(on.volcanoBiome(m, -3462 >> 2, 106 >> 2, -4666 >> 2).is(Biomes.THE_END));
        var kind = PlanetSites.kind("malpais");
        assertSame(kind, PlanetSites.byBiome("realistic_worldgen:malpais"));
        // Ask the same registered search for the marker used in this isolated codec.
        kind = new PlanetSites.Kind(kind.id(), kind.label(), "minecraft:end_barrens", kind.ground(), kind.search());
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
        var away = new PlanetSites.Query(m, -4200, 3700, 600, 1, Long.MAX_VALUE);
        var found = search.find(away.checking(kind, on));
        assertEquals(1, found.hits().size());
        var site = found.hits().getFirst().site();
        assertTrue(manager.getBiome(site.x(), site.y(), site.z()).is(Biomes.END_BARRENS));
        var refused = new PlanetSites.Query(m, -4200, 3700, 600, 1, Long.MAX_VALUE, (a,b,c) -> false);
        assertTrue(search.find(refused).sampledMiss());

        assertTrue(Double.isFinite(m.column(2558, 1518).water()));
        assertFalse(Malpais.claims(m, 2558, 1518, m.column(2558, 1518)));
    }
}
