package org.realisticworldgen.fabric;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Decoder;
import com.mojang.serialization.DynamicOps;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;

/** 26.3 dens replaced the floor with full bedding blocks. Keep it solid without publishing a registry alias. */
public final class LegacyDenBedding {
    private static final Identifier OLD = Identifier.parse("realistic_worldgen:den_bedding");
    private static final Identifier FLOOR = Identifier.parse("minecraft:coarse_dirt");
    private static final ResourceKey<Block> RETIRED = ResourceKey.create(Registries.BLOCK, OLD);
    private static final ResourceKey<Block> REPLACEMENT = ResourceKey.create(Registries.BLOCK, FLOOR);

    private LegacyDenBedding() {}

    /** Handle only failed saved-state and item ID reads. Leave working entries, JSON and network codecs alone. */
    public static <A> Codec<A> reading(Codec<A> codec, Registry<?> registry) {
        return Codec.of(codec, new Decoder<A>() {
            @Override public <T> DataResult<Pair<A, T>> decode(DynamicOps<T> ops, T input) {
                var result = codec.decode(ops, input);
                if (result.isSuccess()) return result;
                boolean match = input instanceof StringTag id ? OLD.toString().equals(id.asString().orElse(""))
                        : registry == BuiltInRegistries.BLOCK && input instanceof CompoundTag state
                        && OLD.toString().equals(state.getStringOr("id", ""));
                if (!match || registry.containsKey(OLD) || !registry.containsKey(FLOOR)) return result;
                return codec.decode(ops, ops.createString(FLOOR.toString()));
            }
        });
    }

    /** Structure templates store the same stateless block as an explicit compound. Respect their own lookup. */
    public static CompoundTag structureEntry(HolderGetter<Block> lookup, CompoundTag entry) {
        if (!OLD.toString().equals(entry.getStringOr("id", "")) || lookup.get(RETIRED).isPresent()
                || lookup.get(REPLACEMENT).isEmpty()) return entry;
        var copy = entry.copy();
        copy.putString("id", FLOOR.toString());
        return copy;
    }
}
