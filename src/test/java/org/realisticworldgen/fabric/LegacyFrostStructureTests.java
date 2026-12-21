package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.MultifaceBlock;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LegacyFrostStructureTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void preservesAllAttachmentsAndWaterWithoutEditingTheTemplate() {
        for (int mask = 1; mask < 64; mask++) {
            for (boolean wet : new boolean[]{false, true}) {
                var film = Blocks.GLOW_LICHEN.defaultBlockState().setValue(MultifaceBlock.WATERLOGGED, wet);
                for (var face : Direction.values()) {
                    film = film.setValue(MultifaceBlock.getFaceProperty(face), (mask & (1 << face.ordinal())) != 0);
                }
                var input = NbtUtils.writeBlockState(film);
                input.putString("id", "realistic_worldgen:hoar_frost");
                input.putString("extra", "realistic_worldgen:hoar_frost");
                var original = input.copy();
                var saved = LegacyFrostPalette.preservedCopy(input);
                assertEquals(original, input);
                assertEquals("realistic_worldgen:surface_frost", saved.getStringOr("id", ""));
                assertEquals("true", saved.getCompound("properties").orElseThrow().getStringOr("preserved", ""));
                saved.getCompound("properties").orElseThrow().remove("preserved");
                saved.putString("id", "realistic_worldgen:hoar_frost");
                assertEquals(original, saved);
            }
        }
    }

    @Test void unrelatedKeysAndAbsentDestinationStayUntouched() {
        var entry = new CompoundTag();
        entry.put("properties", new CompoundTag());
        for (String id : new String[]{"minecraft:snow", "other:hoar_frost", "realistic_worldgen:surface_frost",
                "realistic_worldgen:hoar_frost"}) {
            entry.putString("id", id);
            assertSame(entry, LegacyFrostPalette.structureEntry(BuiltInRegistries.BLOCK, entry));
        }
    }
}
