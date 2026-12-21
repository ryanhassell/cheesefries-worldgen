package org.realisticworldgen.fabric;

import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.StringTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LegacyWildlifeRemnantsTests {
    private static final String SPENT = "realistic_worldgen:spent_salmon";

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void spentPilesDecayToTheOriginalFluidInSectionsAndTemplates() {
        var registry = BuiltInRegistries.BLOCK;
        var codec = LegacyDenBedding.reading(LegacyFrostPalette.reading(BlockState.CODEC), registry);
        for (int fish = 1; fish <= 4; fish++) {
            for (boolean wet : new boolean[]{false, true}) {
                var properties = new CompoundTag();
                properties.putString("waterlogged", Boolean.toString(wet));
                properties.putString("fish", Integer.toString(fish));
                var entry = new CompoundTag();
                entry.putString("id", SPENT);
                entry.put("properties", properties);
                entry.putString("marker", SPENT);
                var original = entry.copy();
                var expected = (wet ? Blocks.WATER : Blocks.AIR).defaultBlockState();
                assertSame(expected, codec.parse(NbtOps.INSTANCE, entry).getOrThrow());
                var template = LegacyDenBedding.structureEntry(registry, entry);
                assertEquals(SPENT, template.getStringOr("marker", ""));
                assertSame(expected, NbtUtils.readBlockState(registry, template));
                assertEquals(original, entry);
            }
        }
        assertTrue(codec.parse(NbtOps.INSTANCE, StringTag.valueOf(SPENT)).getOrThrow().isAir());
        assertFalse(codec.parse(NbtOps.INSTANCE, StringTag.valueOf("realistic_worldgen:fur_tufts")).isSuccess());
        assertTrue(registry.getOptional(Identifier.parse(SPENT)).isEmpty());
    }

    @Test void recoverOnlyKnownSavedStacksWithoutAddingRegistryNames() {
        var registry = BuiltInRegistries.ITEM;
        var codec = LegacyDenBedding.reading(registry.holderByNameCodec(), registry);
        var drops = Map.of("spent_salmon", "salmon", "fish_bones", "bone_meal",
                "scattered_bones", "bone", "fur_tufts", "brown_carpet");
        drops.forEach((old, target) -> {
            String key = "realistic_worldgen:" + old;
            var result = codec.parse(NbtOps.INSTANCE, StringTag.valueOf(key)).getOrThrow();
            assertEquals(Identifier.parse("minecraft:" + target), registry.getKey(result.value()));
            assertFalse(codec.parse(JsonOps.INSTANCE, new JsonPrimitive(key)).isSuccess());
            assertTrue(registry.getOptional(Identifier.parse(key)).isEmpty());
        });
        assertFalse(codec.parse(NbtOps.INSTANCE, StringTag.valueOf("other:fish_bones")).isSuccess());
        assertFalse(codec.parse(NbtOps.INSTANCE, StringTag.valueOf("realistic_worldgen:rock_scratches")).isSuccess());
    }
}
