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

    @Test void chimneysAndIceAreRecoveredIndependentlyOnlyWhenAbsent() {
        var codec = PlanetBiomeSource.CODEC.fieldOf("biome_source").codec();
        String chimneys = "realistic_worldgen:fairy_chimneys";
        String plains = "minecraft:plains";
        var input = source(chimneys);
        input.getCompoundOrEmpty("biome_source").putString("crystal_caves", OLD);
        for (var fairy : new String[]{chimneys, plains}) {
            for (var ice : new String[]{OLD, VANILLA}) {
                var ops = lookup(fairy, ice).createSerializationContext(NbtOps.INSTANCE);
                var original = input.copy();
                var saved = codec.encodeStart(ops, codec.parse(ops, input).getOrThrow()).getOrThrow();
                assertEquals(original, input);
                var expected = source(fairy);
                expected.getCompoundOrEmpty("biome_source").putString("crystal_caves", ice);
                assertEquals(codec.encodeStart(ops, codec.parse(ops, expected).getOrThrow()).getOrThrow(), saved);
                assertEquals(saved, codec.encodeStart(ops, codec.parse(ops, saved).getOrThrow()).getOrThrow());
            }
        }
        var missing = lookup(plains);
        var ops = missing.createSerializationContext(NbtOps.INSTANCE);
        assertFalse(codec.parse(ops, source("other:fairy_chimneys")).isSuccess());
        assertFalse(codec.parse(lookup(VANILLA).createSerializationContext(NbtOps.INSTANCE), source(chimneys)).isSuccess());
        assertFalse(codec.parse(missing.createSerializationContext(JsonOps.INSTANCE),
                NbtOps.INSTANCE.convertTo(JsonOps.INSTANCE, source(chimneys))).isSuccess());
        var bad = source(chimneys);
        bad.getCompoundOrEmpty("biome_source").putString("glaciers", "other:missing");
        assertFalse(codec.parse(ops, bad).isSuccess());
    }

    @Test void oldRiverSlotsRetireOnlyForMissingDefaultKeysInSavedWorlds() {
        var codec = PlanetBiomeSource.CODEC.fieldOf("biome_source").codec();
        String river = "minecraft:river";
        for (var slot : RiverWaterClasses.BIOMES) {
            String id = "realistic_worldgen:" + slot.field;
            var old = source(id);
            old.getCompoundOrEmpty("biome_source").putString(slot.field, id);
            var registry = lookup(river);
            var ops = registry.createSerializationContext(NbtOps.INSTANCE);
            var restored = codec.parse(ops, old).getOrThrow();
            assertFalse(restored.has(slot));
            assertEquals(codec.encodeStart(ops, codec.parse(ops, source(river)).getOrThrow()).getOrThrow(),
                    codec.encodeStart(ops, restored).getOrThrow(), id);
            assertEquals(id, old.getCompoundOrEmpty("biome_source").getStringOr(slot.field, ""));
            // A third-party data pack may still provide that river. New JSON is strict.
            var installed = lookup(id, river).createSerializationContext(NbtOps.INSTANCE);
            assertTrue(codec.parse(installed, old).getOrThrow().has(slot));
            assertFalse(codec.parse(registry.createSerializationContext(JsonOps.INSTANCE),
                    NbtOps.INSTANCE.convertTo(JsonOps.INSTANCE, old)).isSuccess());
            assertNull(PlanetSites.byBiome(id));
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
