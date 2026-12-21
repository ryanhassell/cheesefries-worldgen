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

/** Saved 26.3 den floors and wildlife remnants. Never publish retired registry aliases. */
public final class LegacyDenBedding {
    private static final Identifier OLD = Identifier.parse("realistic_worldgen:den_bedding");
    private static final Identifier FLOOR = Identifier.parse("minecraft:coarse_dirt");
    private static final Identifier SPENT = Identifier.parse("realistic_worldgen:spent_salmon");
    private static final Identifier WATER = Identifier.parse("minecraft:water");
    private static final Identifier AIR = Identifier.parse("minecraft:air");

    private LegacyDenBedding() {}

    // Preserve one unit per stored item. Bone and salmon choices follow the old single-pile drops.
    // Sheared tufts were a brown wool floor decoration. Never put solid carpet in an old den passage.
    private static Identifier item(String id) {
        return switch (id) {
            case "realistic_worldgen:den_bedding" -> FLOOR;
            case "realistic_worldgen:fish_bones" -> Identifier.parse("minecraft:bone_meal");
            case "realistic_worldgen:scattered_bones" -> Identifier.parse("minecraft:bone");
            case "realistic_worldgen:fur_tufts" -> Identifier.parse("minecraft:brown_carpet");
            case "realistic_worldgen:spent_salmon" -> Identifier.parse("minecraft:salmon");
            default -> null;
        };
    }

    private static Identifier block(String id, CompoundTag state) {
        if (OLD.toString().equals(id)) return FLOOR;
        if (!SPENT.toString().equals(id)) return null;
        // Match SpentSalmonBlock's final decay. A compact state was dry by default.
        if (state == null) return AIR;
        return switch (state.getCompoundOrEmpty("properties").getStringOr("waterlogged", "")) {
            case "true" -> WATER;
            case "false" -> AIR;
            default -> null;
        };
    }

    /** Handle only failed saved-state and item ID reads. Leave working entries, JSON and network codecs alone. */
    public static <A> Codec<A> reading(Codec<A> codec, Registry<?> registry) {
        return Codec.of(codec, new Decoder<A>() {
            @Override public <T> DataResult<Pair<A, T>> decode(DynamicOps<T> ops, T input) {
                var result = codec.decode(ops, input);
                if (result.isSuccess()) return result;
                var state = input instanceof CompoundTag tag && registry == BuiltInRegistries.BLOCK ? tag : null;
                String id = input instanceof StringTag key ? key.asString().orElse("")
                        : state == null ? "" : state.getStringOr("id", "");
                var target = registry == BuiltInRegistries.ITEM ? item(id) : block(id, state);
                if (target == null || registry.containsKey(Identifier.parse(id)) || !registry.containsKey(target))
                    return result;
                return codec.decode(ops, ops.createString(target.toString()));
            }
        });
    }

    /** Structure templates use their own lookup and explicit compounds. */
    public static CompoundTag structureEntry(HolderGetter<Block> lookup, CompoundTag entry) {
        String id = entry.getStringOr("id", "");
        var target = block(id, entry);
        if (target == null || lookup.get(ResourceKey.create(Registries.BLOCK, Identifier.parse(id))).isPresent()
                || lookup.get(ResourceKey.create(Registries.BLOCK, target)).isEmpty()) return entry;
        var copy = entry.copy();
        copy.putString("id", target.toString());
        if (SPENT.toString().equals(id)) copy.remove("properties");
        return copy;
    }
}
