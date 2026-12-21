package org.realisticworldgen.fabric;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Decoder;
import com.mojang.serialization.DynamicOps;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Only unresolved old palette entries become preserved frost. Never change a working registry key. */
public final class LegacyFrostPalette {
    private static final Identifier OLD = Identifier.parse("realistic_worldgen:hoar_frost");
    private static final ResourceKey<Block> RETIRED = ResourceKey.create(Registries.BLOCK, OLD);
    private static final ResourceKey<Block> SURFACE = ResourceKey.create(Registries.BLOCK,
            Identifier.parse("realistic_worldgen:surface_frost"));

    private LegacyFrostPalette() {}

    /** Keep the template's own lookup authoritative. A missing block would otherwise decode as air. */
    public static CompoundTag structureEntry(HolderGetter<Block> lookup, CompoundTag entry) {
        if (!OLD.toString().equals(entry.getStringOr("id", "")) || lookup.get(RETIRED).isPresent()
                || lookup.get(SURFACE).filter(holder -> holder.value() instanceof SurfaceFrostBlock).isEmpty()
                || entry.getCompound("properties").isEmpty()) return entry;
        return preservedCopy(entry);
    }

    static CompoundTag preservedCopy(CompoundTag entry) {
        var copy = entry.copy();
        copy.putString("id", SURFACE.identifier().toString());
        copy.getCompound("properties").orElseThrow().putString(SurfaceFrostBlock.PRESERVED.getName(), "true");
        return copy;
    }

    public static Codec<BlockState> reading(Codec<BlockState> codec) {
        if (BuiltInRegistries.BLOCK.containsKey(OLD)) return codec;
        return Codec.of(codec, new Decoder<BlockState>() {
            @Override public <T> DataResult<Pair<BlockState, T>> decode(DynamicOps<T> ops, T input) {
                var result = codec.decode(ops, input);
                if (result.isSuccess() || ops.get(input, "id").flatMap(ops::getStringValue).result()
                        .filter(OLD.toString()::equals).isEmpty()) return result;
                // 26.3 encoded all six attachment flags and waterlogged under properties.
                var changed = ops.update(input, "id", ignored -> ops.createString(SURFACE.identifier().toString()));
                var recovered = codec.decode(ops, changed);
                if (recovered.result().filter(pair -> pair.getFirst().getBlock() instanceof SurfaceFrostBlock).isEmpty())
                    return result;
                return recovered.map(pair -> pair.mapFirst(state -> state.setValue(SurfaceFrostBlock.PRESERVED, true)));
            }
        });
    }
}
