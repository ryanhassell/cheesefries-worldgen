package org.realisticworldgen.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CraftingPreviewTests {
    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        for (var item : List.of(Items.COAL, Items.GLASS, Items.GOLD_NUGGET)) {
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
}
