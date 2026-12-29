package org.realisticworldgen.fabric;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.BrewingStandMenu;
import net.minecraft.world.inventory.CartographyTableMenu;
import net.minecraft.world.inventory.ItemCombinerMenu;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.gamerules.GameRules;

/** Server close policy for the optional Naturalist and for field work in shared menus. */
public final class FieldTransfers {
    private FieldTransfers() {}

    private static final Identifier NATURALIST = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "naturalist_table");
    private static final Identifier PAGE = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "field_page");
    private static final Identifier BOOK = Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "fauna_minecraftia");

    private static boolean fieldTrim(ItemStack stack) {
        if (stack.isEmpty()) return false;
        var trim = stack.get(DataComponents.TRIM);
        var material = trim == null ? stack.get(DataComponents.PROVIDES_TRIM_MATERIAL) : trim.material();
        return material != null && (material.is(NewOreItems.CHROMIUM_TRIM)
                || material.unwrapKey().filter(FieldMineralTrims.MATERIALS::contains).isPresent());
    }

    /** The survey can be gone after checkout, leaving only spare blanks or panes. */
    public interface SurveyChange {
        boolean cheesefries$hasSurveyChange(ItemStack stack);

        static boolean track(ItemStack spent, ItemStack payment) {
            return payment.getCount() > 1 && (payment.is(Items.MAP) || payment.is(Items.GLASS_PANE))
                    && SurveyTable.lead(spent) != null;
        }
    }

    public interface SurveyPickup {
        boolean cheesefries$carryingChange(SurveyChange sale, ItemStack cursor);
    }

    public static boolean active(AbstractContainerMenu menu) {
        if (menu instanceof net.minecraft.world.inventory.SmithingMenu smith) {
            // The player owns the inputs and cursor, never the preview.
            if (fieldTrim(smith.getCarried())) return true;
            for (int slot = 0; slot < smith.getResultSlot(); slot++) {
                if (fieldTrim(smith.getSlot(slot).getItem())) return true;
            }
            return false;
        }
        // Only the cursor belongs to the player. The chest keeps its own inventory.
        if (menu instanceof LeadLinedChestMenu) return !menu.getCarried().isEmpty();
        // The five-slot blast furnace owns its stock, even if the player dies with a split stack.
        if (menu instanceof FluxBlastFurnaceMenu) return !menu.getCarried().isEmpty();
        // Worldgen can run without Mobs. Match the registered table, never a vanilla anvil or smithy.
        if (menu instanceof ItemCombinerMenu) {
            return BuiltInRegistries.MENU.getOptional(NATURALIST).filter(type -> type == menu.getType()).isPresent();
        }
        if (menu instanceof net.minecraft.world.inventory.CraftingMenu table) return salting(table);
        if (menu instanceof net.minecraft.world.inventory.InventoryMenu inventory) return salting(inventory);
        if (menu instanceof CartographyTableMenu) {
            var map = menu.getSlot(CartographyTableMenu.MAP_SLOT).getItem();
            var extra = menu.getSlot(CartographyTableMenu.ADDITIONAL_SLOT).getItem();
            if (AtlasProspects.isAtlas(extra) || SurveyTable.lead(map) != null
                    || AtlasProspects.isAtlas(menu.getCarried()) || SurveyTable.lead(menu.getCarried()) != null) return true;
            if (!map.isEmpty() || !(menu.getSlot(CartographyTableMenu.RESULT_SLOT) instanceof SurveyChange change)) return false;
            if (!extra.isEmpty() && change.cheesefries$hasSurveyChange(extra)) return true;
            return !menu.getCarried().isEmpty() && menu.getSlot(CartographyTableMenu.ADDITIONAL_SLOT) instanceof SurveyPickup pickup
                    && pickup.cheesefries$carryingChange(change, menu.getCarried());
        }
        if (menu instanceof BrewingStandMenu) return gemBottle(menu.getCarried());
        if (!(menu instanceof MerchantMenu trade)) return false;
        var result = trade.getSlot(2).getItem();
        if (fieldSale(trade.getCarried()) || fieldSale(result)) return true;

        // Shift-click or a hotbar swap can buy the last page or journal and leave
        // only change. There may no longer be an active offer or a cursor stack.
        if (!result.isEmpty() || !BuiltInRegistries.ITEM.containsKey(PAGE)) return false;
        var first = trade.getSlot(0).getItem();
        var second = trade.getSlot(1).getItem();
        if (first.isEmpty() && second.isEmpty()) return false;
        for (var offer : trade.getOffers()) {
            if (offer.getUses() == 0 || !naturalistSale(offer.getResult())) continue;
            if (change(offer, first, second) || change(offer, second, first)) return true;
        }
        return false;
    }

    // Check both payment orientations and allow either cost to have been spent in full.
    private static boolean change(MerchantOffer offer, ItemStack first, ItemStack second) {
        return (first.isEmpty() || offer.getItemCostA().test(first))
                && (second.isEmpty() || offer.getItemCostB().filter(cost -> cost.test(second)).isPresent());
    }

    private static boolean salting(net.minecraft.world.inventory.AbstractCraftingMenu menu) {
        // Count the player's cursor and inputs only. The result is still a preview until taken.
        if (saltOrMeal(menu.getCarried())) return true;
        for (var slot : menu.getInputGridSlots()) {
            if (saltOrMeal(slot.getItem())) return true;
        }
        return false;
    }

    private static boolean saltOrMeal(ItemStack stack) {
        return !stack.isEmpty() && (stack.getItem() instanceof SaltItem || SaltedFoods.isSalted(stack.getItem()));
    }

    // Protect the distinct gem brews. Opal produces ordinary vanilla Luck.
    private static boolean gemBottle(ItemStack stack) {
        if (!stack.is(Items.POTION) && !stack.is(Items.SPLASH_POTION) && !stack.is(Items.LINGERING_POTION)) return false;
        var contents = stack.get(DataComponents.POTION_CONTENTS);
        return contents != null && contents.potion().filter(potion ->
                potion.is(OpalExperiment.ANTIDOTE) || potion.is(OpalExperiment.HEALTH_BOOST)
                        || potion.is(OpalExperiment.GLOWING)).isPresent();
    }

    private static boolean fieldSale(ItemStack stack) {
        return naturalistSale(stack) || SurveyTable.lead(stack) != null;
    }

    private static boolean naturalistSale(ItemStack stack) {
        if (stack.isEmpty()) return false;
        var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return PAGE.equals(id) || BOOK.equals(id);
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
        } else if (player.containerMenu == player.inventoryMenu) {
            // No external screen to close for the player's own crafting grid.
            player.doCloseContainer();
        } else {
            player.closeContainer();
        }
    }
}
