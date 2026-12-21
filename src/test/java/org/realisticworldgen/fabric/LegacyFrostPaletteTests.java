package org.realisticworldgen.fabric;

import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LegacyFrostPaletteTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void existingResolutionWinsAndUnavailableTargetsKeepTheOriginalFailure() {
        var input = new CompoundTag();
        input.putString("id", "realistic_worldgen:hoar_frost");
        var properties = new CompoundTag();
        properties.putString("north", "true");
        properties.putString("waterlogged", "true");
        input.put("properties", properties);
        var copy = input.copy();
        var existing = Blocks.SNOW.defaultBlockState();
        var installed = Codec.STRING.fieldOf("id").xmap(id -> existing, state -> "realistic_worldgen:hoar_frost").codec();
        assertSame(existing, LegacyFrostPalette.reading(installed).parse(NbtOps.INSTANCE, input).getOrThrow());
        // The plain unit registry has neither retired frost nor Worldgen's surface frost.
        var result = LegacyFrostPalette.reading(BlockState.CODEC).parse(NbtOps.INSTANCE, input);
        assertTrue(result.error().orElseThrow().message().contains("realistic_worldgen:hoar_frost"));
        assertEquals(copy, input);
    }

    @Test void unrelatedWaterloggedStatesKeepTheirFaces() {
        var codec = LegacyFrostPalette.reading(BlockState.CODEC);
        for (var state : Blocks.RESIN_CLUMP.getStateDefinition().getPossibleStates()) {
            var saved = codec.encodeStart(NbtOps.INSTANCE, state).getOrThrow();
            assertSame(state, codec.parse(NbtOps.INSTANCE, saved).getOrThrow());
        }
    }

    @Test void weatherAndPreservedFrostShareAllSixFaceModels() throws IOException {
        var file = Path.of("src/main/resources/assets/realistic_worldgen/blockstates/surface_frost.json");
        var parts = JsonParser.parseString(Files.readString(file)).getAsJsonObject().getAsJsonArray("multipart");
        var faces = new HashSet<String>();
        for (var entry : parts) {
            var when = entry.getAsJsonObject().getAsJsonObject("when");
            assertEquals(1, when.size());
            var key = when.keySet().iterator().next();
            assertTrue(when.get(key).getAsBoolean());
            assertTrue(faces.add(key));
            assertEquals("realistic_worldgen:block/surface_frost",
                    entry.getAsJsonObject().getAsJsonObject("apply").get("model").getAsString());
        }
        assertEquals(Set.of("north","south","east","west","up","down"), faces);
    }
}
