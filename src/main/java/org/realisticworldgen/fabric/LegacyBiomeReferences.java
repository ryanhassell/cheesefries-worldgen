package org.realisticworldgen.fabric;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;

/** Older custom climate maps can still reference 26.3 Ice Caves even after its dedicated slot was retired. */
final class LegacyBiomeReferences {
    private static final String OLD = "realistic_worldgen:ice_caves";

    private LegacyBiomeReferences() {}

    static MapCodec<PlanetBiomeSource> reading(MapCodec<PlanetBiomeSource> fields) {
        return fields.mapResult(new MapCodec.ResultFunction<>() {
            @Override public <T> DataResult<PlanetBiomeSource> apply(DynamicOps<T> ops, MapLike<T> input,
                    DataResult<PlanetBiomeSource> result) {
                // Keep new JSON packs strict and give installed biomes first claim.
                if (result.isSuccess() || !(ops.empty() instanceof Tag)
                        || Biome.CODEC.parse(ops, ops.createString(OLD)).isSuccess()) return result;
                var data = ops.convertTo(NbtOps.INSTANCE, ops.createMap(input.entries()));
                if (!(data instanceof CompoundTag saved)) return result;
                var copy = saved.copy();
                boolean changed = false;
                for (var slot : PlanetBiomeSource.Named.values()) changed |= replace(copy, slot.field);
                for (var entry : copy.getListOrEmpty("overrides"))
                    if (entry instanceof CompoundTag rule) changed |= replace(rule, "biome");
                for (var entry : copy.getListOrEmpty("biomes"))
                    if (entry instanceof CompoundTag point) changed |= replace(point, "biome");
                if (!changed) return result;
                var retry = fields.codec().parse(ops, NbtOps.INSTANCE.convertTo(ops, copy));
                return retry.isSuccess() ? retry : result;
            }

            @Override public <T> RecordBuilder<T> coApply(DynamicOps<T> ops, PlanetBiomeSource value,
                    RecordBuilder<T> prefix) {
                return prefix;
            }
        });
    }

    private static boolean replace(CompoundTag data, String field) {
        if (!OLD.equals(data.getStringOr(field, ""))) return false;
        data.putString(field, Biomes.ICE_CAVES.identifier().toString());
        return true;
    }
}
