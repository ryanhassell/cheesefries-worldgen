package org.realisticworldgen.client;

import java.util.List;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.realisticworldgen.fabric.GoldPanContent;
import org.realisticworldgen.fabric.NewOreItems;
import org.realisticworldgen.fabric.UraniumGlassContent;

/** Hide just the name of a live table result that would give away its untested ingredient. */
public final class CraftingPreview {
    private CraftingPreview() {}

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
        if (shown.is(Items.GOLD_NUGGET) && shown.getCount() == 1)
            return matches(menu.getInputGridSlots(), GoldPanContent.GOLD_FLAKE, GoldPanContent.GOLD_FLAKE, unknown);
        if (shown.is(UraniumGlassContent.GLASS_ITEM) && shown.getCount() == 8)
            return matches(menu.getInputGridSlots(), NewOreItems.RAW_URANIUM, Items.GLASS, unknown);
        return false;
    }

    // Both recipes fill all nine cells. The only sampled family is present at the centre.
    static boolean matches(List<Slot> grid, Item centre, Item border, Predicate<ItemStack> hidden) {
        if (grid.size() != 9) return false;
        for (int i = 0; i < 9; i++) {
            var stack = grid.get(i).getItem();
            if (stack.isEmpty() || !stack.is(i == 4 ? centre : border)) return false;
        }
        return hidden.test(grid.get(4).getItem());
    }
}
