package org.realisticworldgen.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Predicate;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeBookCategories;
import net.minecraft.world.item.crafting.display.FurnaceRecipeDisplay;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;
import net.minecraft.world.item.crafting.display.ShapedCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import net.minecraft.util.context.ContextMap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CraftingPreviewTests {
    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        for (var item : List.of(Items.COAL, Items.GLASS, Items.GOLD_NUGGET, Items.IRON_NUGGET,
                Items.COPPER_NUGGET, Items.IRON_INGOT, Items.GOLD_INGOT, Items.COPPER_INGOT, Items.GOLD_BLOCK,
                Items.FURNACE, Items.CRAFTING_TABLE, Items.GOLDEN_CARROT, Items.CARROT, Items.LANTERN)) {
            var holder = item.builtInRegistryHolder();
            if (!holder.areComponentsBound()) holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
    }

    private static List<Slot> grid(Item centre, Item border) {
        var cells = new SimpleContainer(9);
        var slots = new ArrayList<Slot>();
        for (int i = 0; i < 9; i++) {
            cells.setItem(i, new ItemStack(i == 4 ? centre : border, i + 1));
            slots.add(new Slot(cells, i, 0, 0, Slot.Section.INPUT));
        }
        return slots;
    }

    @Test void everyCellMustMatchBeforeTheViewerIsQueried() {
        for (var border : List.of(Items.GLASS, Items.COAL)) {
            var cells = grid(Items.COAL, border);
            var sample = cells.get(4).getItem();
            assertTrue(CraftingPreview.matches(cells, Items.COAL, border, s -> s == sample));
            assertFalse(CraftingPreview.matches(cells, Items.COAL, border, s -> false));
            assertFalse(CraftingPreview.matches(cells.subList(0, 4), Items.COAL, border, s -> fail()));
            for (var slot : cells) {
                var stack = slot.getItem();
                slot.set(ItemStack.EMPTY);
                assertFalse(CraftingPreview.matches(cells, Items.COAL, border, s -> fail()));
                slot.set(new ItemStack(Items.GOLD_NUGGET));
                assertFalse(CraftingPreview.matches(cells, Items.COAL, border, s -> fail()));
                slot.set(stack);
            }
            assertTrue(CraftingPreview.matches(cells, Items.COAL, border, s -> s == sample));
            for (int i = 0; i < cells.size(); i++) assertEquals(i + 1, cells.get(i).getItem().getCount());
        }
    }

    @Test void glassRequiresTheSampleInTheMiddle() {
        var cells = grid(Items.COAL, Items.GLASS);
        var sample = cells.get(4).getItem();
        cells.get(4).set(cells.get(0).getItem());
        cells.get(0).set(sample);
        assertFalse(CraftingPreview.matches(cells, Items.COAL, Items.GLASS, s -> fail()));
    }

    @Test void compressionRequiresAnExactLiveGridAndAnUntestedFamily() {
        var grid = grid(Items.GOLD_NUGGET, Items.GOLD_NUGGET);
        var ingot = new ItemStack(Items.GOLD_INGOT);
        var original = grid.get(0).getItem();
        assertTrue(CraftingPreview.nuggetGrid(grid, ingot, s -> s.is(Items.GOLD_NUGGET)));
        assertFalse(CraftingPreview.nuggetGrid(grid, ingot, s -> false));
        assertFalse(CraftingPreview.nuggetGrid(grid, ingot.copyWithCount(9), s -> fail()));
        assertFalse(CraftingPreview.nuggetGrid(grid, new ItemStack(Items.IRON_INGOT), s -> fail()));
        grid.get(0).set(ItemStack.EMPTY);
        assertFalse(CraftingPreview.nuggetGrid(grid, ingot, s -> fail()));
        grid.get(0).set(original);
        var carrot = grid(Items.CARROT, Items.GOLD_NUGGET);
        assertTrue(CraftingPreview.nuggetGrid(carrot, new ItemStack(Items.GOLDEN_CARROT), s -> s.is(Items.GOLD_NUGGET)));
        assertFalse(CraftingPreview.nuggetGrid(grid, new ItemStack(Items.LANTERN), s -> fail()));
    }

    private static RecipeDisplayEntry recipe(int id, Item input, int cells, Item output, int count) {
        var ingredients = java.util.Collections.nCopies(cells, Ingredient.of(input).display());
        var result = new SlotDisplay.ItemStackSlotDisplay(new ItemStackTemplate(output, count));
        var table = new SlotDisplay.ItemSlotDisplay(Items.CRAFTING_TABLE);
        var display = cells == 9 ? new ShapedCraftingRecipeDisplay(3, 3, ingredients, result, table)
                : new ShapelessCraftingRecipeDisplay(ingredients, result, table);
        return new RecipeDisplayEntry(new RecipeDisplayId(id), display, OptionalInt.empty(),
                RecipeBookCategories.CRAFTING_MISC, Optional.empty());
    }

    @Test void unlockedVanillaNuggetsAndNamedResultsArePrivatePerViewer() {
        var grains = List.of(Items.GOLD_NUGGET, Items.COPPER_NUGGET, Items.IRON_NUGGET);
        var ingots = List.of(Items.GOLD_INGOT, Items.COPPER_INGOT, Items.IRON_INGOT);
        for (int i = 0; i < grains.size(); i++) {
            Item grain = grains.get(i), ingot = ingots.get(i);
            Predicate<ItemStack> unknown = s -> s.is(grain);
            var loose = recipe(0, ingot, 1, grain, 9);
            var packed = recipe(1, grain, 9, ingot, 1);
            assertTrue(CraftingPreview.reveals(packed.display(), unknown));
            assertFalse(CraftingPreview.reveals(packed.display(), s -> false));
            for (var entry : List.of(loose, packed)) {
                var group = new RecipeCollection(List.of(entry));
                var result = entry.resultItems(ContextMap.EMPTY).getFirst();
                var query = result.typeHolder().unwrapKey().orElseThrow().identifier().toString();
                assertFalse(CraftingPreview.matches(group, query, ContextMap.EMPTY, Item.TooltipContext.EMPTY, unknown));
                assertTrue(CraftingPreview.matches(group, query, ContextMap.EMPTY, Item.TooltipContext.EMPTY, s -> false));
                assertEquals(List.of(entry), group.getRecipes());
            }
        }
    }

    @Test void furnaceChecksTheCurrentIngredientFamilyAndViewerOnly() {
        // Registered vanilla grains stand in for the raw silver and zinc samples in modded recipes.
        var metal = Ingredient.of(Items.IRON_NUGGET).display();
        var other = Ingredient.of(Items.GOLD_NUGGET).display();
        var hosts = Ingredient.of(Items.COAL, Items.IRON_NUGGET).display();
        var result = new SlotDisplay.ItemStackSlotDisplay(new ItemStackTemplate(Items.IRON_INGOT, 1));
        var station = new SlotDisplay.ItemSlotDisplay(Items.FURNACE);
        var preview = new FurnaceRecipeDisplay(metal, other, result, station, 200, 0.7f);
        var tagged = new FurnaceRecipeDisplay(hosts, other, result, station, 100, 0.7f);
        var swapped = new FurnaceRecipeDisplay(other, metal, result, station, 200, 0.7f);
        Predicate<ItemStack> unknown = s -> s.is(Items.IRON_NUGGET);
        assertTrue(CraftingPreview.reveals(preview, unknown));
        assertTrue(CraftingPreview.reveals(tagged, unknown));
        assertFalse(CraftingPreview.reveals(preview, s -> false));
        assertFalse(CraftingPreview.reveals(swapped, s -> true));
        assertTrue(CraftingPreview.reveals(preview, unknown));
        var entry = new RecipeDisplayEntry(new RecipeDisplayId(3), tagged, OptionalInt.empty(),
                RecipeBookCategories.FURNACE_MISC, Optional.empty());
        var group = new RecipeCollection(List.of(entry));
        assertFalse(CraftingPreview.matches(group, "minecraft:iron_ingot", ContextMap.EMPTY, Item.TooltipContext.EMPTY, unknown));
        assertTrue(CraftingPreview.matches(group, "minecraft:iron_ingot", ContextMap.EMPTY, Item.TooltipContext.EMPTY, s -> false));
    }

    @Test void searchPreservesGenuineMixedMatchesIncludingTheSameIngotFromABlock() {
        var packed = recipe(0, Items.GOLD_NUGGET, 9, Items.GOLD_INGOT, 1);
        var unpacked = recipe(1, Items.GOLD_BLOCK, 1, Items.GOLD_INGOT, 9);
        var other = recipe(2, Items.COAL, 1, Items.GLASS, 1);
        Predicate<ItemStack> unknown = s -> s.is(Items.GOLD_NUGGET);
        assertFalse(CraftingPreview.reveals(unpacked.display(), unknown));
        var mixed = new RecipeCollection(List.of(packed, other));
        assertFalse(CraftingPreview.matches(mixed, "minecraft:gold_ingot", ContextMap.EMPTY, Item.TooltipContext.EMPTY, unknown));
        assertTrue(CraftingPreview.matches(mixed, "minecraft:glass", ContextMap.EMPTY, Item.TooltipContext.EMPTY, unknown));
        var both = new RecipeCollection(List.of(packed, unpacked));
        assertTrue(CraftingPreview.matches(both, "minecraft:gold_ingot", ContextMap.EMPTY, Item.TooltipContext.EMPTY, unknown));
    }
}
