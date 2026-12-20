package org.realisticworldgen.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.Biomes;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

class MoorDeltaBiomeTests {
    @Test void basinFloorRejectsColdSteepOrDissectedRiverMouths() {
        assertTrue(MoorDeltaBiomes.basinFloor(.29, 24.72, 0));
        assertFalse(MoorDeltaBiomes.basinFloor(-.28, 26.1, 0));
        assertFalse(MoorDeltaBiomes.basinFloor(.41, 155, 0));
        assertFalse(MoorDeltaBiomes.basinFloor(.29, 24.72, .004));
    }

    @Test void olderSavesKeepTheirZoningAndCopiesKeepTheOptIn() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var ops = VanillaRegistries.createWorldLookup().createSerializationContext(JsonOps.INSTANCE);
        var codec = PlanetBiomeSource.CODEC.codec();
        // Distinct markers outside the overworld. No optional Biomes dependency.
        JsonObject json = JsonParser.parseString("""
                {"preset":"minecraft:overworld","heather_moor":"minecraft:the_end",
                 "inland_delta":"minecraft:end_barrens"}
                """).getAsJsonObject();
        var legacy = codec.parse(ops, json).getOrThrow();
        assertFalse(codec.encodeStart(ops, legacy.unboundCopy()).getOrThrow()
                .getAsJsonObject().has("moor_delta_claims"));
        json.addProperty("moor_delta_claims", true);
        var enabled = codec.parse(ops, json).getOrThrow().unboundCopy();
        var saved = codec.encodeStart(ops, enabled).getOrThrow();
        assertTrue(saved.getAsJsonObject().get("moor_delta_claims").getAsBoolean());
        var restored = codec.parse(ops, saved).getOrThrow();
        assertEquals(legacy.possibleBiomes(), restored.possibleBiomes());

        var p = new PlanetModel(847L, PlanetConfig.Size.SMALL.config());
        legacy.bind(p);
        restored.bind(p);
        int x = -7454 >> 2, z = -3678 >> 2, y = 118 >> 2;
        assertNull(legacy.moorOrDelta(p, x, y, z));
        assertTrue(restored.getNoiseBiome(x, y, z, null).is(Biomes.THE_END));
        assertFalse(legacy.getNoiseBiome(x, y, z, null).is(Biomes.THE_END));
        assertNull(restored.moorOrDelta(p, x, y - 5, z));
        assertNull(restored.moorOrDelta(p, x, y + 5, z));

        json.remove("heather_moor");
        var deltaOnly = codec.parse(ops, json).getOrThrow();
        deltaOnly.bind(p);
        assertSame(legacy.getNoiseBiome(x, y, z, null), deltaOnly.getNoiseBiome(x, y, z, null));
        json.remove("inland_delta");
        assertNull(codec.parse(ops, json).getOrThrow().moorOrDelta(p, x, y, z));
    }
}
