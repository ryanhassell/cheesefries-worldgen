package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.Lifecycle;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import net.minecraft.world.level.biome.MobSpawnSettings;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LegacyBiomeReferencesTests {
    private static final String OLD = "realistic_worldgen:ice_caves";
    private static final String VANILLA = "minecraft:ice_caves";
    private static final String PARAMETERS = """
            {"temperature":0,"humidity":0,"continentalness":0,"erosion":0,"depth":0,"weirdness":0,"offset":0}
            """;

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static HolderLookup.Provider lookup(String... keys) {
        var registry = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        for (var id : keys) {
            registry.register(ResourceKey.create(Registries.BIOME, Identifier.parse(id)),
                    new Biome.BiomeBuilder().temperature(.3F).downfall(.2F)
                            .specialEffects(new BiomeSpecialEffects.Builder().waterColor(1).build())
                            .generationSettings(BiomeGenerationSettings.EMPTY).mobSpawnSettings(MobSpawnSettings.EMPTY)
                            .build(), RegistrationInfo.BUILT_IN);
        }
        registry.freeze();
        return HolderLookup.Provider.create(Stream.of(registry));
    }

    private static CompoundTag source(String id) {
        var data = JsonParser.parseString("""
                {"biome_source":{
                  "biomes":[{"biome":"%s","parameters":%s}],
                  "overrides":[{"id":"realistic_worldgen:ice_caves","biome":"%s","parameters":%s,"weight":3.5,"priority":11}],
                  "crystal_caves":"%s",
                  "moor_delta_claims":true
                }}
                """.formatted(id, PARAMETERS, id, PARAMETERS, id));
        return (CompoundTag) JsonOps.INSTANCE.convertTo(NbtOps.INSTANCE, data);
    }

    @Test void recoversSavedHoldersWithoutRewritingRuleIdsOrEnablingOtherClaims() {
        var codec = PlanetBiomeSource.CODEC.fieldOf("biome_source").codec();
        var input = source(OLD);
        for (var key : new String[]{VANILLA, OLD}) {
            var ops = lookup(key).createSerializationContext(NbtOps.INSTANCE);
            var restored = codec.parse(ops, input).getOrThrow();
            assertEquals(source(OLD), input);
            var saved = codec.encodeStart(ops, restored.unboundCopy()).getOrThrow();
            var reference = codec.parse(ops, source(key)).getOrThrow();
            assertEquals(codec.encodeStart(ops, reference).getOrThrow(), saved);
            assertEquals(saved, codec.encodeStart(ops, codec.parse(ops, saved).getOrThrow()).getOrThrow());
            var body = ((CompoundTag) saved).getCompoundOrEmpty("biome_source");
            assertEquals(OLD, body.getListOrEmpty("overrides").getCompoundOrEmpty(0).getStringOr("id", ""));
            assertTrue(body.getBooleanOr("moor_delta_claims", false));
            assertFalse(body.contains("bubble_lake_claims"));
            assertFalse(body.contains("malpais_claims"));
        }
    }

    @Test void rejectsNewPackErrorsAndOtherMissingKeys() {
        var codec = PlanetBiomeSource.CODEC.fieldOf("biome_source").codec();
        var registry = lookup(VANILLA);
        var ops = registry.createSerializationContext(NbtOps.INSTANCE);
        var json = NbtOps.INSTANCE.convertTo(JsonOps.INSTANCE, source(OLD));
        assertFalse(codec.parse(registry.createSerializationContext(JsonOps.INSTANCE), json).isSuccess());
        assertFalse(codec.parse(ops, source("other:ice_caves")).isSuccess());
        assertFalse(codec.parse(lookup("minecraft:plains").createSerializationContext(NbtOps.INSTANCE), source(OLD)).isSuccess());
        var bad = source(OLD);
        bad.getCompoundOrEmpty("biome_source").putString("glaciers", "other:missing");
        assertFalse(codec.parse(ops, bad).isSuccess());
    }
}
