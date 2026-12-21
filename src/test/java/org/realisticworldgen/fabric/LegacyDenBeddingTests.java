package org.realisticworldgen.fabric;

import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.StringTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LegacyDenBeddingTests {
    private static final String OLD = "realistic_worldgen:den_bedding";

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void restoresOnlyTheRetiredFloorInSavedPalettes() {
        var codec = LegacyDenBedding.reading(LegacyFrostPalette.reading(BlockState.CODEC), BuiltInRegistries.BLOCK);
        var state = codec.parse(NbtOps.INSTANCE, StringTag.valueOf(OLD)).getOrThrow();
        assertTrue(state.is(Blocks.COARSE_DIRT));
        assertTrue(state.isSolid());
        assertFalse(codec.encodeStart(NbtOps.INSTANCE, state).getOrThrow().toString().contains(OLD));
        assertTrue(codec.parse(NbtOps.INSTANCE, StringTag.valueOf("minecraft:dirt")).getOrThrow().is(Blocks.DIRT));
        assertFalse(codec.parse(NbtOps.INSTANCE, StringTag.valueOf("other:den_bedding")).isSuccess());
        assertFalse(codec.parse(JsonOps.INSTANCE, new JsonPrimitive(OLD)).isSuccess());
        assertTrue(BuiltInRegistries.BLOCK.getOptional(Identifier.parse(OLD)).isEmpty());
    }

    @Test void templateUsesItsOwnLookupAndPreservesExtraData() {
        var entry = new CompoundTag();
        entry.putString("id", OLD);
        entry.putString("custom", OLD);
        var saved = LegacyDenBedding.structureEntry(BuiltInRegistries.BLOCK, entry);
        assertTrue(NbtUtils.readBlockState(BuiltInRegistries.BLOCK, saved).is(Blocks.COARSE_DIRT));
        assertEquals(OLD, saved.getStringOr("custom", ""));
        assertEquals(OLD, entry.getStringOr("id", ""));
        assertSame(saved, LegacyDenBedding.structureEntry(BuiltInRegistries.BLOCK, saved));
    }

    @Test void recoversNbtItemIdsWithoutAdvertisingRetiredItems() {
        var registry = BuiltInRegistries.ITEM;
        var codec = LegacyDenBedding.reading(registry.holderByNameCodec(), registry);
        assertSame(Items.COARSE_DIRT, codec.parse(NbtOps.INSTANCE, StringTag.valueOf(OLD)).getOrThrow().value());
        assertFalse(codec.parse(JsonOps.INSTANCE, new JsonPrimitive(OLD)).isSuccess());
        assertFalse(codec.parse(NbtOps.INSTANCE, StringTag.valueOf("realistic_worldgen:berry_stain")).isSuccess());
        assertTrue(registry.getOptional(Identifier.parse(OLD)).isEmpty());
    }
}
