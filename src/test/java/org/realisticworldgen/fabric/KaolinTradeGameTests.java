package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.GameType;

public final class KaolinTradeGameTests {
    // Use the game's trade loader with the actual level registries. Skip AI work schedules.
    private static final class Trader extends Villager {
        Trader(ServerLevel world, int rank) {
            super(EntityTypes.VILLAGER, world);
            setVillagerData(getVillagerData().withProfession(world.registryAccess(), ProspectorContent.PROFESSION)
                    .withLevel(rank));
        }

        void promote(ServerLevel world) {
            setVillagerData(getVillagerData().withLevel(2));
            updateTrades(world);
        }
    }

    private static Trader reload(ServerLevel world, int rank, MerchantOffers stock) {
        var ops = world.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var saved = MerchantOffers.CODEC.encodeStart(ops, stock).getOrThrow();
        var loaded = new Trader(world, rank);
        loaded.setOffers(MerchantOffers.CODEC.parse(ops, saved).getOrThrow());
        return loaded;
    }

    private static boolean clay(MerchantOffer sale) {
        return sale.getResult().is(KaolinContent.KAOLIN.asItem());
    }

    private static MerchantOffer checkStock(GameTestHelper test, Trader trader) {
        var offers = trader.getOffers();
        test.assertTrue(offers.stream().filter(KaolinTradeGameTests::clay).count() == 1, "One clay sale");
        test.assertTrue(offers.stream().anyMatch(o -> o.getResult().is(GoldPanContent.GOLD_PAN))
                && offers.stream().anyMatch(o -> o.getResult().is(GoldPanContent.HAND_LENS))
                && offers.stream().anyMatch(o -> o.getBaseCostA().is(Items.FLINT))
                && offers.stream().anyMatch(o -> o.getBaseCostA().is(Items.GRAVEL)), "Original ordinary stock");
        return offers.stream().filter(KaolinTradeGameTests::clay).findFirst().orElseThrow();
    }

    @GameTest public void freshTradeRestocksAndUnlocksFiring(GameTestHelper test) {
        var world = test.getLevel();
        var trader = new Trader(world, 1);
        test.assertTrue(trader.getOffers().size() == 2, "Novice remains unchanged");
        trader.promote(world);
        var sale = checkStock(test, trader);
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        var fire = ResourceKey.create(Registries.RECIPE, ProspectorContent.id("polished_kaolin"));
        test.assertTrue(!player.getRecipeBook().contains(fire), "No recipe from browsing");
        var payment = new ItemStack(Items.EMERALD, 8);
        test.assertTrue(!sale.take(new ItemStack(Items.EMERALD), ItemStack.EMPTY), "Underpayment");
        for (int i = 0; i < 4; i++) {
            test.assertTrue(!sale.isOutOfStock() && sale.take(payment, ItemStack.EMPTY), "Payment");
            var goods = sale.assemble();
            trader.notifyTrade(sale);
            test.assertTrue(ItemStack.matches(goods, new ItemStack(KaolinContent.KAOLIN, 4)), "Four unfired blocks");
            player.getInventory().add(goods);
        }
        player.inventoryMenu.broadcastChanges();
        test.assertTrue(sale.isOutOfStock() && payment.isEmpty()
                && player.getInventory().countItem(KaolinContent.KAOLIN.asItem()) == 16, "Finite stock");
        test.assertTrue(player.getRecipeBook().contains(fire) && SampleKnowledge.known(player).isEmpty(),
                "Clay unlocks the furnace recipe without identifying any minerals");
        var loaded = reload(world, 2, trader.getOffers());
        test.assertTrue(checkStock(test, loaded).isOutOfStock(), "Uses persist");
        loaded.restock();
        test.assertTrue(checkStock(test, loaded).getUses() == 0, "Restock restores the same sale");
        test.succeed();
    }

    @GameTest public void oldOffersSurviveAndOnlyANewPromotionAddsClay(GameTestHelper test) {
        var world = test.getLevel();
        var novice = new Trader(world, 1);
        var saved = novice.getOffers();
        saved.getFirst().increaseUses();
        var older = reload(world, 1, saved);
        test.assertTrue(older.getOffers().stream().noneMatch(KaolinTradeGameTests::clay), "Saved novice");
        var first = older.getOffers().getFirst();
        older.promote(world);
        checkStock(test, older);
        test.assertTrue(older.getOffers().getFirst() == first && first.getUses() == 1, "Promotion appends");
        // Recreate a pre-update apprentice rack including any local map the world supplied.
        var previous = older.getOffers().copy();
        previous.removeIf(KaolinTradeGameTests::clay);
        var apprentice = reload(world, 2, previous);
        test.assertTrue(apprentice.getOffers().size() == previous.size()
                && apprentice.getOffers().getFirst().getUses() == 1, "No reroll on load");
        apprentice.restock();
        test.assertTrue(apprentice.getOffers().stream().noneMatch(KaolinTradeGameTests::clay)
                && apprentice.getOffers().getFirst().getUses() == 0, "Existing rack only restocks");
        test.succeed();
    }
}
