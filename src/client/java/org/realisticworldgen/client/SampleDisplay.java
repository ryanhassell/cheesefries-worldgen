package org.realisticworldgen.client;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.searchtree.FullTextSearchTree;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.equipment.trim.ArmorTrim;
import org.realisticworldgen.fabric.SampleKnowledge;

/** Resolve against the viewer on each display. No name or knowledge is stored on the stack. */
public final class SampleDisplay {
    private SampleDisplay() {}

    public static boolean hidden(ItemStack stack) {
        return SampleKnowledge.unknown(Minecraft.getInstance().player, stack);
    }

    // Only the enclosing local tooltip has a reader. Vanilla creates child stacks and
    // asks for their hover names directly, without passing that player along.
    private static final ScopedValue<Predicate<ItemStack>> CONTAINER_READER = ScopedValue.newInstance();

    public static void withContainerReader(Predicate<ItemStack> hidden, Runnable draw) {
        ScopedValue.where(CONTAINER_READER, hidden).run(draw);
    }

    public static boolean hiddenInContainer(ItemStack child) {
        return CONTAINER_READER.isBound() && CONTAINER_READER.get().test(child);
    }

    public static Component label() {
        return Component.translatable("item.realistic_worldgen.unidentified_sample");
    }

    // A copy can share the exact ArmorTrim with the result. Vanilla passes each stack's own
    // component map to its tooltip, so check identity before consulting the addition.
    public static boolean hiddenTrimPreview(ArmorTrim trim, DataComponentGetter source,
                                            ItemStack result, ItemStack base, ItemStack addition,
                                            Predicate<ItemStack> hidden) {
        if (result.isEmpty() || source != result.getComponents() || trim != result.get(DataComponents.TRIM))
            return false;
        if (base.isEmpty() || trim.equals(base.get(DataComponents.TRIM)) || addition.isEmpty()) return false;
        return trim.material().equals(addition.get(DataComponents.PROVIDES_TRIM_MATERIAL)) && hidden.test(addition);
    }

    /** All tooltip entry points show the same instruction without exposing the stack's identity. */
    public static List<Component> unidentifiedLines() {
        return List.of(label(), Component.translatable("tooltip.realistic_worldgen.unidentified_sample")
                .withStyle(ChatFormatting.GRAY));
    }

    /** Like vanilla, a hidden tooltip stays hidden except in the creative catalogue. */
    public static List<Component> lines(ItemStack stack, TooltipFlag flag) {
        if (!flag.isCreative() && stack.getOrDefault(DataComponents.TOOLTIP_DISPLAY, TooltipDisplay.DEFAULT).hideTooltip())
            return new ArrayList<>();
        // Other Fabric tooltip callbacks may append rows.
        return new ArrayList<>(unidentifiedLines());
    }

    /** Do not put a viewer-dependent name into vanilla's shared asynchronous search index. */
    public static List<ItemStack> search(List<ItemStack> matches, Collection<ItemStack> catalogue, String input,
                                         Predicate<ItemStack> hidden) {
        var shown = new ArrayList<ItemStack>(matches.size());
        for (var stack : matches) if (!hidden.test(stack)) shown.add(stack);
        if (!input.startsWith("#") && label().getString().toLowerCase(Locale.ROOT).contains(input.toLowerCase(Locale.ROOT)))
            for (var stack : catalogue) if (hidden.test(stack)) shown.add(stack);
        return shown;
    }

    // A recipe group may contain BOTH vanilla diamonds and unidentified gems. Keep genuine visible matches.
    public static boolean matches(List<ItemStack> results, String query, Item.TooltipContext context,
                                  Predicate<ItemStack> hidden) {
        var visible = results.stream().filter(hidden.negate()).toList();
        if (visible.isEmpty()) return false;
        var index = new FullTextSearchTree<ItemStack>(
                s -> s.getTooltipLines(context, null, TooltipFlag.NORMAL).stream()
                        .map(c -> ChatFormatting.stripFormatting(c.getString()).trim()).filter(s1 -> !s1.isEmpty()),
                s -> s.typeHolder().unwrapKey().stream().map(ResourceKey::identifier), visible);
        return !index.search(query).isEmpty();
    }
}
