package org.realisticworldgen.fabric;

import java.util.List;
import java.util.function.BiConsumer;
import net.fabricmc.fabric.api.item.v1.DefaultItemComponentEvents;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.food.Foods;
import net.minecraft.world.item.Item;

public final class FoodRules {
    private FoodRules() {}

    public static final float PLAIN_FACTOR = .60F;

    public static final float SALTED_FACTOR = 1.25F;

    /** One vanilla food: the item, today's properties (the game's own {@code Foods} constant), and whether a salted
     *  version exists (cooked foods only). */
    public record Row(String item, FoodProperties today, boolean salted) {
        public FoodProperties plain() { return scaled(today, PLAIN_FACTOR); }
        public FoodProperties saltedProperties() { return scaled(today, SALTED_FACTOR); }
    }

    private static Row both(String item, FoodProperties today) { return new Row(item, today, true); }
    private static Row plainOnly(String item, FoodProperties today) { return new Row(item, today, false); }

    /** Table 6.1, written against {@code Foods} by item. The table cannot be read off the item (the component map has
     *  no getter), so it is here. */
    public static final List<Row> VANILLA = List.of(
            both("minecraft:cooked_beef", Foods.COOKED_BEEF),
            both("minecraft:cooked_porkchop", Foods.COOKED_PORKCHOP),
            both("minecraft:cooked_mutton", Foods.COOKED_MUTTON),
            both("minecraft:cooked_salmon", Foods.COOKED_SALMON),
            both("minecraft:cooked_chicken", Foods.COOKED_CHICKEN),
            both("minecraft:cooked_rabbit", Foods.COOKED_RABBIT),
            both("minecraft:cooked_cod", Foods.COOKED_COD),
            both("minecraft:bread", Foods.BREAD),
            both("minecraft:baked_potato", Foods.BAKED_POTATO),

            plainOnly("minecraft:rabbit_stew", Foods.RABBIT_STEW),
            plainOnly("minecraft:mushroom_stew", Foods.MUSHROOM_STEW),
            plainOnly("minecraft:beetroot_soup", Foods.BEETROOT_SOUP),
            plainOnly("minecraft:suspicious_stew", Foods.SUSPICIOUS_STEW),
            plainOnly("minecraft:golden_carrot", Foods.GOLDEN_CARROT),
            plainOnly("minecraft:pumpkin_pie", Foods.PUMPKIN_PIE),
            plainOnly("minecraft:spider_eye", Foods.SPIDER_EYE),
            plainOnly("minecraft:carrot", Foods.CARROT),
            plainOnly("minecraft:beetroot", Foods.BEETROOT),
            plainOnly("minecraft:apple", Foods.APPLE),
            plainOnly("minecraft:chorus_fruit", Foods.CHORUS_FRUIT),
            plainOnly("minecraft:beef", Foods.BEEF),
            plainOnly("minecraft:porkchop", Foods.PORKCHOP),
            plainOnly("minecraft:rabbit", Foods.RABBIT),
            plainOnly("minecraft:mutton", Foods.MUTTON),
            plainOnly("minecraft:chicken", Foods.CHICKEN),
            plainOnly("minecraft:melon_slice", Foods.MELON_SLICE),
            plainOnly("minecraft:poisonous_potato", Foods.POISONOUS_POTATO),
            plainOnly("minecraft:potato", Foods.POTATO),
            plainOnly("minecraft:dried_kelp", Foods.DRIED_KELP),
            plainOnly("minecraft:rotten_flesh", Foods.ROTTEN_FLESH),
            plainOnly("minecraft:honey_bottle", Foods.HONEY_BOTTLE),
            plainOnly("minecraft:cod", Foods.COD),
            plainOnly("minecraft:salmon", Foods.SALMON),
            plainOnly("minecraft:cookie", Foods.COOKIE),
            plainOnly("minecraft:sweet_berries", Foods.SWEET_BERRIES),
            plainOnly("minecraft:glow_berries", Foods.GLOW_BERRIES),
            plainOnly("minecraft:tropical_fish", Foods.TROPICAL_FISH),
            plainOnly("minecraft:pufferfish", Foods.PUFFERFISH));

    /** Left as they are: the golden apples, whose effects are the point. */
    public static final List<FoodProperties> UNCHANGED = List.of(Foods.GOLDEN_APPLE, Foods.ENCHANTED_GOLDEN_APPLE);

    /** Saturation points for a nutrition and a saturation modifier: what {@code Builder.saturationModifier} computes. */
    public static float points(int nutrition, float modifier) { return nutrition * modifier * 2F; }

    /** A food with today's nutrition and its saturation scaled by {@code factor}; {@code canAlwaysEat} kept. */
    public static FoodProperties scaled(FoodProperties today, float factor) {
        return new FoodProperties(today.nutrition(), today.saturation() * factor, today.canAlwaysEat());
    }

    /** The mod's raw or plain food: today's nutrition and modifier, saturation at {@link #PLAIN_FACTOR} of today's.
     *  Every {@code .food(} in the mod goes through this. */
    public static FoodProperties plain(int nutrition, float todayModifier) {
        return new FoodProperties(nutrition, points(nutrition, todayModifier) * PLAIN_FACTOR, false);
    }

    /** The salted version of a mod food (NO-17): same nutrition, saturation at {@link #SALTED_FACTOR} of today's. */
    public static FoodProperties salted(int nutrition, float todayModifier) {
        return new FoodProperties(nutrition, points(nutrition, todayModifier) * SALTED_FACTOR, false);
    }

    /** Hands every vanilla food and its plain properties to {@code sink} (item id, properties). */
    public static void forEachVanillaPlain(BiConsumer<String, FoodProperties> sink) {
        for (Row row : VANILLA) sink.accept(row.item(), row.plain());
    }

    /** Registers the vanilla half. A Fabric event, never reached by a unit test (the component map is not bound there). */
    public static void register() {
        DefaultItemComponentEvents.MODIFY.register(context -> forEachVanillaPlain((id, food) -> {
            Item item = BuiltInRegistries.ITEM.getValue(Identifier.parse(id));
            context.modify(item, builder -> builder.set(DataComponents.FOOD, food));
        }));
    }
}
