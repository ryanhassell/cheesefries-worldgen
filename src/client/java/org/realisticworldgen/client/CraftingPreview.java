package org.realisticworldgen.client;

import java.util.List;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.display.FurnaceRecipeDisplay;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;
import net.minecraft.world.item.crafting.display.ShapedCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import org.realisticworldgen.fabric.GoldPanContent;
import org.realisticworldgen.fabric.NewOreItems;
import org.realisticworldgen.fabric.SampleCatalog;
import org.realisticworldgen.fabric.UraniumGlassContent;
import org.realisticworldgen.mixin.SampleRecipeLookup;

/** Keep identifying recipe previews private until the viewer knows the sample. */
public final class CraftingPreview {
    private CraftingPreview() {}
    private static final Identifier SAPPHIRE_GLASS = Identifier.fromNamespaceAndPath("realistic_worldgen", "sapphire_glass");

    public static Component label() {
        return Component.translatable("gui.realistic_worldgen.crafting_result");
    }

    public static boolean hidden(ResultSlot slot, ItemStack shown) {
        if (shown.isEmpty()) return false;
        var client = Minecraft.getInstance();
        if (client == null || !client.isSameThread() || client.player == null
                || !(client.gui.screen() instanceof CraftingScreen screen)) return false;
        var menu = screen.getMenu();
        return menu == client.player.containerMenu && hidden(menu, slot, shown, SampleDisplay::hidden);
    }

    static boolean hidden(CraftingMenu menu, Slot slot, ItemStack shown, Predicate<ItemStack> unknown) {
        if (menu.getResultSlot() != slot || shown != slot.getItem() || shown.isEmpty()) return false;
        if (nuggetGrid(menu.getInputGridSlots(), shown, unknown)) return true;
        if (shown.is(Items.GOLD_NUGGET) && shown.getCount() == 1)
            return matches(menu.getInputGridSlots(), GoldPanContent.GOLD_FLAKE, GoldPanContent.GOLD_FLAKE, unknown);
        if (shown.getCount() == 8 && SAPPHIRE_GLASS.equals(BuiltInRegistries.ITEM.getKey(shown.getItem())))
            return matches(menu.getInputGridSlots(), NewOreItems.SAPPHIRE, Items.GLASS, unknown);
        if (shown.is(UraniumGlassContent.GLASS_ITEM) && shown.getCount() == 8)
            return matches(menu.getInputGridSlots(), NewOreItems.RAW_URANIUM, Items.GLASS, unknown);
        return false;
    }

    // Only products that actually name the metal. A gold pan uses iron, and a plain lantern
    // does not identify its ingredient. Neither is a reason to mask the output.
    private static Item grain(Item product) {
        if (product == Items.GOLD_INGOT || product == Items.GOLDEN_CARROT || product == Items.GOLDEN_DANDELION)
            return Items.GOLD_NUGGET;
        if (product == Items.IRON_INGOT || product == Items.IRON_CHAIN) return Items.IRON_NUGGET;
        if (product == Items.COPPER_INGOT || product == Items.COPPER_CHAIN.weathering().unaffected()
                || product == Items.COPPER_LANTERN.weathering().unaffected()
                || product == Items.COPPER_TORCH) return Items.COPPER_NUGGET;
        var id = BuiltInRegistries.ITEM.getKey(product);
        if (!id.getNamespace().equals("realistic_worldgen")) return null;
        return switch (id.getPath()) {
            case "silver_ingot", "silver_arrow" -> NewOreItems.SILVER_NUGGET;
            case "bronze_ingot", "bronze_lantern" -> NewOreItems.BRONZE_NUGGET;
            case "tin_ingot" -> NewOreItems.TIN_NUGGET;
            case "lead_ingot" -> NewOreItems.LEAD_NUGGET;
            case "zinc_ingot" -> NewOreItems.ZINC_NUGGET;
            case "platinum_ingot" -> NewOreItems.PLATINUM_NUGGET;
            case "chromium_ingot" -> NewOreItems.CHROMIUM_NUGGET;
            default -> null;
        };
    }

    private static boolean ingot(Item product) {
        return BuiltInRegistries.ITEM.getKey(product).getPath().endsWith("_ingot");
    }

    static boolean nuggetGrid(List<Slot> grid, ItemStack result, Predicate<ItemStack> unknown) {
        var nugget = grain(result.getItem());
        if (nugget == null) return false;
        if (ingot(result.getItem()))
            return result.getCount() == 1 && matches(grid, nugget, nugget, unknown);
        for (var cell : grid)
            if (cell.getItem().is(nugget)) return unknown.test(cell.getItem());
        return false;
    }

    // In 26.4.1 even a single Ingredient normally arrives as a TagSlotDisplay.
    private static Item single(SlotDisplay slot) {
        return switch (slot) {
            case SlotDisplay.ItemSlotDisplay item -> item.item().value();
            case SlotDisplay.ItemStackSlotDisplay item -> item.stack().item().value();
            case SlotDisplay.TagSlotDisplay tag when tag.tag().size() == 1 -> tag.tag().get(0).value();
            default -> null;
        };
    }

    // The unlock toast draws an item directly, bypassing both search and tooltip masking.
    public static ItemStack unlockIcon(RecipeDisplay display, ItemStack result, Predicate<ItemStack> unknown) {
        if (result.isEmpty()) return result;
        return unknown.test(result) || reveals(display, unknown) ? new ItemStack(Items.KNOWLEDGE_BOOK) : result;
    }

    public static boolean reveals(RecipeDisplay display, Predicate<ItemStack> unknown) {
        // Picking up raw ore can unlock smelting and blasting before the viewer tests it.
        // Check the ingredient (including multi-host tags), never the fuel or a finished stack.
        if (display instanceof FurnaceRecipeDisplay furnace) {
            var product = single(furnace.result());
            if (product == null || !ingot(product)) return false;
            var id = BuiltInRegistries.ITEM.getKey(product);
            if (!id.getNamespace().equals("realistic_worldgen") && !id.getNamespace().equals("minecraft")) return false;
            for (var sample : furnace.ingredient().resolveForStacks(ContextMap.EMPTY)) {
                var family = SampleCatalog.key(sample);
                if (family != null && id.getPath().equals(family + "_ingot") && unknown.test(sample)) return true;
            }
            return false;
        }
        var inputs = switch (display) {
            case ShapedCraftingRecipeDisplay shaped -> shaped.ingredients();
            case ShapelessCraftingRecipeDisplay shapeless -> shapeless.ingredients();
            default -> null;
        };
        if (inputs == null) return false;
        var product = single(display.result());
        if (product == null) return false;
        if (SAPPHIRE_GLASS.equals(BuiltInRegistries.ITEM.getKey(product))
                && display instanceof ShapedCraftingRecipeDisplay shaped
                && shaped.width() == 3 && shaped.height() == 3 && inputs.size() == 9) {
            for (int i = 0; i < 9; i++)
                if (single(inputs.get(i)) != (i == 4 ? NewOreItems.SAPPHIRE : Items.GLASS)) return false;
            return unknown.test(new ItemStack(NewOreItems.SAPPHIRE));
        }
        var nugget = grain(product);
        if (nugget == null) return false;
        if (ingot(product)) {
            if (inputs.size() != 9) return false;
            for (var slot : inputs) if (single(slot) != nugget) return false;
        } else if (inputs.stream().noneMatch(slot -> single(slot) == nugget)) return false;
        return unknown.test(new ItemStack(nugget));
    }

    // Look up the displayed recipe, not just the output. A block unpacking into ingots
    // may share the same group, result item and viewer with a nugget recipe.
    public static boolean reveals(RecipeDisplayId id) {
        var player = Minecraft.getInstance().player;
        if (player == null) return false;
        var entry = ((SampleRecipeLookup) player.getRecipeBook()).realistic_worldgen$known().get(id);
        return entry != null && reveals(entry.display(), SampleDisplay::hidden);
    }

    public static boolean matches(RecipeCollection group, String query, ContextMap slots,
                                  Item.TooltipContext context, Predicate<ItemStack> unknown) {
        for (var entry : group.getRecipes()) {
            var display = entry.display();
            var result = single(display.result());
            if ((result != null && unknown.test(new ItemStack(result))) || reveals(display, unknown)) {
                if (group.getRecipes().size() == 1) return false;
                var visible = group.getRecipes().stream().filter(e -> !reveals(e.display(), unknown))
                        .flatMap(e -> e.resultItems(slots).stream()).toList();
                return SampleDisplay.matches(visible, query, context, unknown);
            }
        }
        return true;
    }

    // All nine cells must agree before consulting knowledge.
    static boolean matches(List<Slot> grid, Item centre, Item border, Predicate<ItemStack> hidden) {
        if (grid.size() != 9) return false;
        for (int i = 0; i < 9; i++) {
            var stack = grid.get(i).getItem();
            if (stack.isEmpty() || !stack.is(i == 4 ? centre : border)) return false;
        }
        return hidden.test(grid.get(4).getItem());
    }
}
