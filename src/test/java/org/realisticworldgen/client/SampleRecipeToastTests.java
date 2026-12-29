package org.realisticworldgen.client;

import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.display.FurnaceRecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapedCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.SampleKnowledge;

import static org.junit.jupiter.api.Assertions.*;

class SampleRecipeToastTests {
    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        for (var item : List.of(Items.GOLD_NUGGET, Items.GOLD_INGOT, Items.GOLD_BLOCK, Items.CRAFTING_TABLE,
                Items.FURNACE, Items.BLAST_FURNACE, Items.COAL, Items.KNOWLEDGE_BOOK)) {
            var holder = item.builtInRegistryHolder();
            if (!holder.areComponentsBound()) holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
        }
    }

    private static final Predicate<ItemStack> NEW_VIEWER = s -> SampleKnowledge.unknown(null, s);

    @Test void looseAndCompressedNuggetsStayPrivateWithoutChangingEitherRecipe() {
        var table = new SlotDisplay.ItemSlotDisplay(Items.CRAFTING_TABLE);
        var grains = new SlotDisplay.ItemStackSlotDisplay(new ItemStackTemplate(Items.GOLD_NUGGET, 9));
        var ingot = new SlotDisplay.ItemSlotDisplay(Items.GOLD_INGOT);
        var loose = new ShapelessCraftingRecipeDisplay(List.of(ingot), grains, table);
        var packed = new ShapedCraftingRecipeDisplay(3, 3,
                Collections.nCopies(9, Ingredient.of(Items.GOLD_NUGGET).display()), ingot, table);
        for (var recipe : List.of(loose, packed)) {
            var result = recipe.result().resolveForFirstStack(ContextMap.EMPTY);
            var original = result.copy();
            assertTrue(CraftingPreview.unlockIcon(recipe, result, NEW_VIEWER).is(Items.KNOWLEDGE_BOOK));
            assertSame(result, CraftingPreview.unlockIcon(recipe, result, s -> false));
            assertTrue(CraftingPreview.unlockIcon(recipe, result, NEW_VIEWER).is(Items.KNOWLEDGE_BOOK));
            assertTrue(ItemStack.matches(original, result));
            assertTrue(ItemStack.matches(original, recipe.result().resolveForFirstStack(ContextMap.EMPTY)));
        }
        var unpack = new ShapelessCraftingRecipeDisplay(List.of(Ingredient.of(Items.GOLD_BLOCK).display()),
                new SlotDisplay.ItemStackSlotDisplay(new ItemStackTemplate(Items.GOLD_INGOT, 9)), table);
        var visible = unpack.result().resolveForFirstStack(ContextMap.EMPTY);
        assertSame(visible, CraftingPreview.unlockIcon(unpack, visible, NEW_VIEWER));
    }

    @Test void furnaceAndBlastFurnaceConsultIngredientKnowledgeAndIgnoreFuel() {
        var metal = Ingredient.of(Items.GOLD_NUGGET).display();
        var fuel = Ingredient.of(Items.COAL).display();
        var ingot = new SlotDisplay.ItemSlotDisplay(Items.GOLD_INGOT);
        var result = new ItemStack(Items.GOLD_INGOT);
        for (var block : List.of(Items.FURNACE, Items.BLAST_FURNACE)) {
            var station = new SlotDisplay.ItemSlotDisplay(block);
            var reveal = new FurnaceRecipeDisplay(metal, fuel, ingot, station, 200, 0.7f);
            assertTrue(CraftingPreview.unlockIcon(reveal, result, NEW_VIEWER).is(Items.KNOWLEDGE_BOOK));
            assertSame(result, CraftingPreview.unlockIcon(reveal, result, s -> false));
            var unrelated = new FurnaceRecipeDisplay(fuel, metal, ingot, station, 200, 0.7f);
            assertSame(result, CraftingPreview.unlockIcon(unrelated, result, NEW_VIEWER));
            assertSame(ItemStack.EMPTY, CraftingPreview.unlockIcon(reveal, ItemStack.EMPTY, s -> fail()));
        }
    }
}
