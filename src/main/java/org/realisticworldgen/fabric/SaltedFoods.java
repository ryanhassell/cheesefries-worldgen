package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.TooltipDisplay;

public final class SaltedFoods {
    private SaltedFoods() {}

    public static final String TOOLTIP_KEY = "tooltip." + RealisticWorldgen.ID + ".salted";
    /** Items whose creative-tab entry waits for the fish to go live (the mob add-on's availability check), as the fish's own do. */
    private static final String NO_GATE = "";

    /** One salted food: the food it is made from (namespaced), today's nutrition and modifier, and the live gate of its fish. */
    public record Entry(String food, int nutrition, float modifier, String gate) {
        public Identifier foodId() { return Identifier.parse(food); }
        /** The salted item's path in this mod's namespace: {@code salted_cooked_beef}. */
        public String path() { return "salted_" + foodId().getPath(); }
        public Identifier id() { return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, path()); }
        /** The model the item definition points at: the food's own, so the icon is the food's tile. */
        public String model() { return foodId().getNamespace() + ":item/" + foodId().getPath(); }
        public boolean gated() { return !gate.isEmpty(); }
    }

    private static Entry mod(String path, int nutrition, float modifier) { return new Entry(RealisticWorldgen.ID + ":" + path, nutrition, modifier, NO_GATE); }
    private static Entry gated(String path, int nutrition, float modifier, String gate) { return new Entry(RealisticWorldgen.ID + ":" + path, nutrition, modifier, gate); }

    /** The mod's cooked foods: item path, nutrition, today's saturation modifier (their {@code .food(FoodRules.plain(n, m))}). */
    public static final List<Entry> MOD = List.of(
            mod("cooked_crayfish", 3, .6F),
            mod("cooked_isopod", 8, .8F),
            mod("cooked_flying_fish", 5, .6F),
            mod("cooked_crab_meat", 5, .6F),
            gated("cooked_anglerfish", 5, .6F, "anglerfish"),
            mod("cooked_brook_trout", 6, .8F),
            mod("cooked_catfish", 6, .7F),
            mod("cooked_eel", 6, .7F),
            gated("cooked_hagfish", 5, .6F, "hagfish"),
            mod("cooked_herring", 5, .6F),
            gated("cooked_pike", 6, .8F, "pike"),
            mod("cooked_flounder", 5, .6F),
            mod("cooked_yellow_perch", 5, .6F),
            mod("cooked_bluegill", 4, .5F),
            mod("cooked_archerfish", 5, .6F),
            gated("cooked_sturgeon", 6, .8F, "sturgeon"));

    /** Vanilla's salted rows, read off {@link FoodRules#VANILLA}: nutrition from the game's own constant, the modifier from its saturation. */
    public static List<Entry> vanilla() {
        var out = new ArrayList<Entry>();
        for (var row : FoodRules.VANILLA) {
            if (!row.salted()) continue;
            int n = row.today().nutrition();
            out.add(new Entry(row.item(), n, row.today().saturation() / (n * 2F), NO_GATE));
        }
        return Collections.unmodifiableList(out);
    }

    /** Every salted food, vanilla's first. */
    public static List<Entry> all() {
        var out = new ArrayList<>(vanilla());
        out.addAll(MOD);
        return Collections.unmodifiableList(out);
    }

    private static final Map<String, Item> ITEMS = new LinkedHashMap<>();

    /** The salted item of a food entry, built once. Eating time is the default food's, as the cooked foods' own. */
    private static Item make(Entry e) {
        return new Item(new Item.Properties().setId(ResourceKey.create(Registries.ITEM, e.id()))
                .food(FoodRules.salted(e.nutrition(), e.modifier())));
    }

    /** The registered salted items by path, in table order (empty before {@link #register}). */
    public static Map<String, Item> items() { return Collections.unmodifiableMap(ITEMS); }

    private static boolean registered;
    /** Called from WorldgenContent.register next to BronzeContent, so the in-memory tests register the same way the game does. */
    static synchronized void register() {
        if (registered) return;
        registered = true;
        registerEntries(vanilla(), gate -> true);
    }

    static void registerAnimals(java.util.function.Predicate<String> live) {
        registerEntries(MOD, live);
    }

    private static void registerEntries(List<Entry> entries, java.util.function.Predicate<String> live) {
        for (var e : entries) {
            Item item = make(e);
            ITEMS.put(e.path(), item);
            Registry.register(BuiltInRegistries.ITEM, e.id(), item);
        }
        CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.FOOD_AND_DRINKS).register(tab -> {
            for (var e : entries) {
                if (e.gated() && !live.test(e.gate())) continue;
                tab.accept(ITEMS.get(e.path()));
            }
        });
    }

    /** True for a salted item of this mod. */
    public static boolean isSalted(Item item) {
        var key = BuiltInRegistries.ITEM.getKey(item);
        return key.getNamespace().equals(RealisticWorldgen.ID) && ITEMS.get(key.getPath()) == item;
    }

    /** Puts "Salted" directly under the name (index 1), gray, as {@link OreTooltips#insert} does and for the same reasons: the
     *  event hands over vanilla's returned list, which is immutable when the tooltip is hidden, so such a stack is left alone. */
    public static void insert(ItemStack stack, List<Component> lines) {
        if (stack.isEmpty() || lines.isEmpty() || !isSalted(stack.getItem())) return;
        if (stack.getOrDefault(DataComponents.TOOLTIP_DISPLAY, TooltipDisplay.DEFAULT).hideTooltip()) return;
        lines.add(1, Component.translatable(TOOLTIP_KEY).withStyle(ChatFormatting.GRAY));
    }
}
