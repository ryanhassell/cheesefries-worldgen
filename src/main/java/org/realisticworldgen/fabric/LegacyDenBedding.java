package org.realisticworldgen.fabric;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Decoder;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.block.Block;

/** Saved 26.3 den floors and wildlife remnants. Never publish retired registry aliases. */
public final class LegacyDenBedding {
    private static final Identifier OLD = Identifier.parse("realistic_worldgen:den_bedding");
    private static final Identifier FLOOR = Identifier.parse("minecraft:coarse_dirt");
    private static final String SOIL = "realistic_worldgen:rich_earth";
    private static final String SCRAPE = "realistic_worldgen:seabed_furrows";
    private static final Identifier DIRT = Identifier.parse("minecraft:dirt");
    private static final Identifier SPENT = Identifier.parse("realistic_worldgen:spent_salmon");
    private static final Identifier RIVER = Identifier.parse("realistic_worldgen:caddis_case");
    private static final Identifier WATER = Identifier.parse("minecraft:water");
    private static final Identifier AIR = Identifier.parse("minecraft:air");

    private LegacyDenBedding() {}

    // Preserve one unit per stored item. Bone and salmon choices follow the old single-pile drops.
    // Sheared tufts were a brown wool floor decoration. Never put solid carpet in an old den passage.
    private static Identifier item(String id) {
        return switch (id) {
            case SOIL -> DIRT;
            case SCRAPE -> Identifier.parse("minecraft:sand");
            case "realistic_worldgen:acorn" -> Identifier.parse("minecraft:oak_sapling");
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
        if (SOIL.equals(id)) return DIRT;
        // This mark sat above the sediment. Restore the source it held, or air for
        // a dry placement. The old default (including compact saves) was wet.
        if (SCRAPE.equals(id)) {
            if (state == null) return WATER;
            return switch (state.getCompoundOrEmpty("properties").getStringOr("waterlogged", "true")) {
                case "true" -> WATER;
                case "false" -> AIR;
                default -> null;
            };
        }
        if (!SPENT.toString().equals(id) && !RIVER.toString().equals(id)) return null;
        // Retired overlays defaulted to dry. Preserve water in both natural and placed cells.
        if (state == null || RIVER.toString().equals(id) && !state.getCompoundOrEmpty("properties").contains("waterlogged")) return AIR;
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
        copy.remove("properties");
        return copy;
    }

    // Retired river litter. Only retry a failed NBT stack read. A clay ball keeps the
    // stack count without granting a metal reward or exposing the old item in registries.
    public static MapCodec<ItemStack> savedStacks(MapCodec<ItemStack> codec) {
        return codec.mapResult(new MapCodec.ResultFunction<ItemStack>() {
            @Override public <T> DataResult<ItemStack> apply(DynamicOps<T> ops, MapLike<T> input,
                                                            DataResult<ItemStack> result) {
                if (result.isSuccess() || !(input.get("id") instanceof StringTag id)
                        || !RIVER.toString().equals(id.asString().orElse(""))
                        || BuiltInRegistries.ITEM.containsKey(RIVER)) return result;
                var key = ops.createString("id");
                var replacement = ops.createString("minecraft:clay_ball");
                var saved = ops.createMap(input.entries().map(pair ->
                        key.equals(pair.getFirst()) ? Pair.of(key, replacement) : pair));
                return ops.getMap(saved).flatMap(map -> codec.decode(ops, map)).map(LegacyDenBedding::clean);
            }

            @Override public <T> RecordBuilder<T> coApply(DynamicOps<T> ops, ItemStack stack, RecordBuilder<T> out) {
                return out;
            }
        });
    }

    private static boolean oldText(Component text, String key) {
        return text != null && text.getContents() instanceof TranslatableContents t && key.equals(t.getKey());
    }

    private static ItemStack clean(ItemStack stack) {
        String name = "item.realistic_worldgen.caddis_case.gold";
        if (oldText(stack.get(DataComponents.ITEM_NAME), name))
            stack.set(DataComponents.ITEM_NAME, stack.getItem().components().get(DataComponents.ITEM_NAME));
        var lore = stack.getOrDefault(DataComponents.LORE, ItemLore.EMPTY);
        var kept = lore.lines().stream().filter(line -> !oldText(line, name + ".hint")).toList();
        if (kept.size() != lore.lines().size()) stack.set(DataComponents.LORE, new ItemLore(kept));
        if (stack.has(DataComponents.CUSTOM_DATA))
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.remove("realistic_worldgen:gold_flecks"));
        return stack;
    }
}
