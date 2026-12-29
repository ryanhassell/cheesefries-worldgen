package org.realisticworldgen.fabric;

import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class ProspectingUpgradeGameTests {
    private static ServerPlayer reader(GameTestHelper test, BlockPos stand) {
        var p = test.makeMockServerPlayerInLevel();
        p.setGameMode(GameType.SURVIVAL);
        p.getInventory().clearContent();
        p.snapTo(Vec3.atBottomCenterOf(stand));
        test.assertTrue(!p.hasInfiniteMaterials() && SampleKnowledge.known(p).isEmpty()
                && !p.getRecipeBook().contains(FuseCordBlock.RECIPE), "Expected a fresh Survival reader");
        return p;
    }

    private static void place(ServerPlayer p, int slot, ItemStack input) {
        p.containerMenu.setCarried(input);
        p.containerMenu.clicked(slot, 0, ContainerInput.PICKUP, p);
    }

    private static ProspectorMenu open(GameTestHelper test, ServerPlayer p, BlockPos table, ItemStack sample, ItemStack ref) {
        var face = p.getX() < table.getX() ? Direction.WEST : Direction.EAST;
        var hit = new BlockHitResult(Vec3.atCenterOf(table).add(face.getStepX() * .5, 0, 0), face, table, false);
        p.gameMode.useItemOn(p, test.getLevel(), p.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
        var menu = (ProspectorMenu) p.containerMenu;
        test.assertTrue(menu.stillValid(p) && !menu.getSlot(0).hasItem() && !menu.getSlot(1).hasItem(), "Shared tray");
        place(p, 0, sample);
        place(p, 1, ref);
        test.assertTrue(menu.getCarried().isEmpty() && menu.canStudy() && menu.hint().equals(Component.empty()),
                "Unexpected pre-test disclosure");
        return menu;
    }

    private static void submit(GameTestHelper test, ServerPlayer p, String action) {
        var menu = (ProspectorMenu) p.containerMenu;
        var sample = menu.getSlot(0).getItem().copy();
        test.assertTrue(menu.action().equals(Component.translatable("menu.realistic_worldgen.prospector.act." + action)),
                "Unexpected study action");
        p.connection.handleContainerButtonClick(new ServerboundContainerButtonClickPacket(menu.containerId, ProspectorMenu.STUDY));
        test.assertTrue(ItemStack.matches(sample, menu.getSlot(0).getItem()) && !menu.getSlot(2).hasItem(),
                "Study must retain the sample and produce no chart");
    }

    @GameTest public void aSharedTableAndBorrowedPagesDoNotShareKnowledge(GameTestHelper test) {
        var at = test.absolutePos(new BlockPos(3, 2, 3));
        var level = test.getLevel();
        level.setBlockAndUpdate(at, ProspectorContent.TABLE.defaultBlockState());
        var owner = reader(test, at.west());
        var peer = reader(test, at.east());
        var borrowed = GuideDiscoveries.merge(new ItemStack(Items.BOOK), Set.of("saltpeter", "peridot"));
        var original = borrowed.copy();
        var salt = open(test, owner, at, new ItemStack(NewOreItems.SALTPETER), new ItemStack(Items.FLINT));
        var gem = open(test, peer, at, new ItemStack(NewOreItems.PERIDOT), borrowed);
        test.assertTrue(!gem.clickMenuButton(owner, ProspectorMenu.STUDY)
                && SampleKnowledge.unknown(peer, gem.getSlot(0).getItem()), "Foreign click or borrowed-book unlock");
        submit(test, owner, "assay");
        test.assertTrue(owner.getRecipeBook().contains(FuseCordBlock.RECIPE) && salt.getSlot(1).getItem().is(Items.FLINT)
                && SampleKnowledge.known(owner).equals(Set.of("saltpeter"))
                && SampleKnowledge.known(peer).isEmpty() && ItemStack.matches(original, gem.getSlot(1).getItem()),
                "Saltpeter assay affected another reader");
        submit(test, peer, "assay");
        FuseCordBlock.unlock(peer);
        test.assertTrue(SampleKnowledge.known(peer).equals(Set.of("peridot"))
                && !peer.getRecipeBook().contains(FuseCordBlock.RECIPE)
                && ItemStack.matches(original, gem.getSlot(1).getItem()), "Borrowed pages became discoveries");
        owner.closeContainer();
        peer.closeContainer();
        var copy = open(test, owner, at, new ItemStack(NewOreItems.SALTPETER), new ItemStack(Items.BOOK));
        submit(test, owner, "record");
        var pages = ProspectorGuide.read(copy.getSlot(1).getItem());
        test.assertTrue(pages != null && pages.finds().equals(Set.of(ProspectorGuide.Supplement.SALTPETER))
                && pages.other().isEmpty() && pages.matches() == 0, "Binding imported the other reader's gem");
        owner.closeContainer();
        test.succeed();
    }

    @GameTest public void returningAndNewCraftersCanUseOneBenchIndependently(GameTestHelper test) {
        var at = test.absolutePos(new BlockPos(3, 2, 3));
        var level = test.getLevel();
        level.setBlockAndUpdate(at, Blocks.CRAFTING_TABLE.defaultBlockState());
        var known = reader(test, at.west());
        var fresh = reader(test, at.east());
        var recipe = level.getServer().getRecipeManager().byKey(FuseCordBlock.RECIPE).orElseThrow();
        test.assertTrue(SampleKnowledge.learn(known, "saltpeter"), "Prepare known specimen");
        known.resetRecipes(List.of(recipe));
        test.assertTrue(!known.getRecipeBook().contains(FuseCordBlock.RECIPE), "Model an older recipe book");
        FuseCordBlock.unlock(known);
        FuseCordBlock.unlock(known);
        FuseCordBlock.unlock(fresh);
        for (var p : List.of(known, fresh)) {
            p.openMenu(level.getBlockState(at).getMenuProvider(level, at));
            int slot = 1;
            for (var item : List.of(NewOreItems.SALTPETER, Items.REDSTONE, Items.STRING, Items.STRING))
                place(p, slot++, new ItemStack(item));
            var grid = (CraftingMenu) p.containerMenu;
            test.assertTrue(ItemStack.matches(grid.getSlot(0).getItem(), new ItemStack(WorldgenContent.FUSE_CORD, 4))
                    && p.getRecipeBook().contains(FuseCordBlock.RECIPE) == (p == known)
                    && SampleKnowledge.unknown(p, grid.getSlot(1).getItem()) == (p == fresh), "Preview leaked knowledge");
        }
        known.containerMenu.clicked(0, 0, ContainerInput.PICKUP, known);
        test.assertTrue(ItemStack.matches(known.containerMenu.getCarried(), new ItemStack(WorldgenContent.FUSE_CORD, 4))
                && ((CraftingMenu) known.containerMenu).getInputGridSlots().stream().noneMatch(slot -> slot.hasItem())
                && !fresh.getRecipeBook().contains(FuseCordBlock.RECIPE)
                && SampleKnowledge.unknown(fresh, fresh.containerMenu.getSlot(1).getItem()), "Shared input or reward");
        fresh.closeContainer();
        known.closeContainer();
        test.assertTrue(SampleKnowledge.known(fresh).isEmpty() && !fresh.getRecipeBook().contains(FuseCordBlock.RECIPE)
                && fresh.getInventory().countItem(NewOreItems.SALTPETER) == 1
                && fresh.getInventory().countItem(Items.STRING) == 2 && fresh.getInventory().countItem(Items.REDSTONE) == 1
                && SampleKnowledge.known(known).equals(Set.of("saltpeter"))
                && known.getRecipeBook().contains(FuseCordBlock.RECIPE), "Cancelled craft learned or lost ingredients");
        test.succeed();
    }
}
