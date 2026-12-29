package org.realisticworldgen.fabric;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.CartographyTableMenu;
import net.minecraft.world.inventory.ItemCombinerMenu;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.gamerules.GameRules;

/** Server close policy for the optional Naturalist and for field work in shared menus. */
public final class FieldTransfers {
    private FieldTransfers() {}

    private static final Identifier NATURALIST = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "naturalist_table");
    private static final Identifier PAGE = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "field_page");
    private static final Identifier BOOK = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "fauna_minecraftia");

    public static boolean active(AbstractContainerMenu menu) {
        // Only the cursor belongs to the player. The chest keeps its own inventory.
        if (menu instanceof LeadLinedChestMenu) return !menu.getCarried().isEmpty();
        // The five-slot blast furnace owns its stock, even if the player dies with a split stack.
        if (menu instanceof FluxBlastFurnaceMenu) return !menu.getCarried().isEmpty();
        // Worldgen can run without Mobs. Match the registered table, never a vanilla anvil or smithy.
        if (menu instanceof ItemCombinerMenu) {
            return BuiltInRegistries.MENU.getOptional(NATURALIST).filter(type -> type == menu.getType()).isPresent();
        }
        if (menu instanceof CartographyTableMenu) {
            return AtlasProspects.isAtlas(menu.getSlot(CartographyTableMenu.ADDITIONAL_SLOT).getItem())
                    || SurveyTable.lead(menu.getSlot(CartographyTableMenu.MAP_SLOT).getItem()) != null
                    || AtlasProspects.isAtlas(menu.getCarried()) || SurveyTable.lead(menu.getCarried()) != null;
        }
        // Exact payment can leave the output slot empty with the purchase still on the cursor.
        return menu instanceof MerchantMenu && (fieldSale(menu.getCarried()) || fieldSale(menu.getSlot(2).getItem()));
    }

    private static boolean fieldSale(ItemStack stack) {
        if (stack.isEmpty()) return false;
        var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return PAGE.equals(id) || BOOK.equals(id) || SurveyTable.lead(stack) != null;
    }

    public static void closeBeforeLoot(ServerPlayer player) {
        if (player.containerMenu instanceof MerchantMenu trade && player.level().getGameRules().get(GameRules.KEEP_INVENTORY)) {
            // MerchantMenu drops both inputs for a dead player even with keepInventory.
            // Detach only unspent change. Vanilla closes the trade and gives the cursor first claim on space.
            var payments = trade.getSlot(0).container;
            var first = payments.removeItemNoUpdate(0);
            var second = payments.removeItemNoUpdate(1);
            player.closeContainer();
            if (!first.isEmpty()) player.getInventory().placeItemBackInInventory(first, Prediction.SERVER_ONLY);
            if (!second.isEmpty()) player.getInventory().placeItemBackInInventory(second, Prediction.SERVER_ONLY);
        } else {
            player.closeContainer();
        }
    }
}
