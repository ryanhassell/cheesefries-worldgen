package org.realisticworldgen.fabric;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;

/** Saved custom climate maps can reference retired biomes outside their former dedicated slots. */
final class LegacyBiomeReferences {
    // Paired installs still supply the inert Chimneys holder. If missing, match the
    // vanilla palette default and the original plains temperature and water tint.
    private static final Map<String, String> FALLBACKS = Map.of(
            "realistic_worldgen:ice_caves", Biomes.ICE_CAVES.identifier().toString(),
            "realistic_worldgen:fairy_chimneys", Biomes.PLAINS.identifier().toString(),
            "realistic_worldgen:muddy_river", Biomes.RIVER.identifier().toString(),
            "realistic_worldgen:clear_river", Biomes.RIVER.identifier().toString(),
            "realistic_worldgen:blackwater_river", Biomes.RIVER.identifier().toString(),
            "realistic_worldgen:meltwater_river", Biomes.RIVER.identifier().toString(),
            "realistic_worldgen:tufa_river", Biomes.RIVER.identifier().toString());

    private LegacyBiomeReferences() {}

    /** Shared by saved biome sources and the Biomes module's chunk palette reader. */
    static String fallback(String id) {
        return FALLBACKS.get(id);
    }

    static MapCodec<PlanetBiomeSource> reading(MapCodec<PlanetBiomeSource> fields) {
        return fields.mapResult(new MapCodec.ResultFunction<>() {
            @Override public <T> DataResult<PlanetBiomeSource> apply(DynamicOps<T> ops, MapLike<T> input,
                    DataResult<PlanetBiomeSource> result) {
                // Keep new JSON packs strict and give installed biomes first claim.
                if (result.isSuccess() || !(ops.empty() instanceof Tag)) return result;
                var missing = new HashMap<String, String>();
                FALLBACKS.forEach((id, fallback) -> {
                    if (Biome.CODEC.parse(ops, ops.createString(id)).isError()) missing.put(id, fallback);
                });
                if (missing.isEmpty()) return result;
                var data = ops.convertTo(NbtOps.INSTANCE, ops.createMap(input.entries()));
                if (!(data instanceof CompoundTag saved)) return result;
                var copy = saved.copy();
                boolean changed = false;
                for (var slot : PlanetBiomeSource.Named.values()) {
                    // Drop a missing default color slot. Vanilla river selection then also
                    // skips the reach lookup on warm channels, just as in the new presets.
                    String id = copy.getStringOr(slot.field, "");
                    if (missing.containsKey(id) && RiverWaterClasses.BIOMES.contains(slot)
                            && id.equals("realistic_worldgen:" + slot.field)) {
                        copy.remove(slot.field);
                        changed = true;
                    } else changed |= replace(copy, slot.field, missing);
                }
                for (var entry : copy.getListOrEmpty("overrides"))
                    if (entry instanceof CompoundTag rule) changed |= replace(rule, "biome", missing);
                for (var entry : copy.getListOrEmpty("biomes"))
                    if (entry instanceof CompoundTag point) changed |= replace(point, "biome", missing);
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

    private static boolean replace(CompoundTag data, String field, Map<String, String> missing) {
        String fallback = missing.get(data.getStringOr(field, ""));
        if (fallback == null) return false;
        data.putString(field, fallback);
        return true;
    }
}
