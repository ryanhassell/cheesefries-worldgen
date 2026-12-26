package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Sediment;

import static org.junit.jupiter.api.Assertions.*;

class DeltaShallowsTests {
    private static PlanetModel.Sample bank(double height, double water, double distance, double river,
                                           double temperature, Sediment sediment, double wetland) {
        return new PlanetModel.Sample(height, water, temperature, .5, 0, 0, 0, 0, 0, 0, sediment,
                0, 0, distance, river, Double.NaN, 0, 0, 0, 0, wetland);
    }

    @Test void onlyShallowOpenRiverMarginsAtTheWaterline() {
        // Medium 847, quart centre (1710,90,-6374). The bed at (1709,90,-6372) belongs to this quart.
        var margin = bank(88.7, 91, .76145, 91, .29, Sediment.SAND, 0);
        assertTrue(MoorDeltaBiomes.shallowWater(margin, 63, 90));
        assertFalse(MoorDeltaBiomes.shallowWater(margin, 63, 86));
        assertFalse(MoorDeltaBiomes.shallowWater(margin, 63, 94));
        assertTrue(MoorDeltaBiomes.shallowWater(bank(89, 91, .75, 91, .2, Sediment.SILT, 0), 63, 90));
        assertTrue(MoorDeltaBiomes.shallowWater(bank(87, 91, .99, 91, .2, Sediment.SILT, 0), 63, 90));
        for (var reject : new PlanetModel.Sample[]{
                bank(86, 91, .8, 91, .2, Sediment.SILT, 0),
                bank(90, 91, .8, 91, .2, Sediment.SILT, 0),
                bank(89, 91, .74, 91, .2, Sediment.SILT, 0),
                bank(89, 91, 1, 91, .2, Sediment.SILT, 0),
                bank(89, 92, .8, 91, .2, Sediment.SILT, 0),
                bank(89, 91, .8, 91, 0, Sediment.SILT, 0),
                bank(89, 91, .8, 91, .2, Sediment.EVAPORITE, 0),
                bank(89, 91, .8, 91, .2, Sediment.SILT, 1),
                bank(89, Double.NEGATIVE_INFINITY, .8, 91, .2, Sediment.SILT, 0)}) {
            assertFalse(MoorDeltaBiomes.shallowWater(reject, 63, 90), reject.toString());
        }
        assertFalse(MoorDeltaBiomes.shallowWater(margin, 91, 90));
    }

    @Test void existingDeltaSourcesDoNotOptInWhenCopiedOrResaved() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var ops = VanillaRegistries.createWorldLookup().createSerializationContext(JsonOps.INSTANCE);
        var codec = PlanetBiomeSource.CODEC.codec();
        var saved = JsonParser.parseString("""
                {"preset":"minecraft:overworld","moor_delta_claims":true,"inland_delta":"minecraft:end_barrens"}
                """).getAsJsonObject();
        var old = codec.parse(ops, saved).getOrThrow().unboundCopy();
        var previous = codec.encodeStart(ops, old).getOrThrow().getAsJsonObject();
        assertTrue(previous.get("moor_delta_claims").getAsBoolean());
        assertFalse(previous.has("delta_shallows"));
        saved.addProperty("delta_shallows", true);
        var fresh = codec.parse(ops, saved).getOrThrow().unboundCopy();
        var encoded = codec.encodeStart(ops, fresh).getOrThrow().getAsJsonObject();
        assertTrue(encoded.get("delta_shallows").getAsBoolean());
        assertEquals(old.possibleBiomes(), codec.parse(ops, encoded).getOrThrow().possibleBiomes());
    }
}
