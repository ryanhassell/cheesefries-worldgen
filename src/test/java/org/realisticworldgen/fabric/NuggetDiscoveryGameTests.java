package org.realisticworldgen.fabric;

import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** A grain is a personal specimen. An assay can add a page, never a host match. */
public final class NuggetDiscoveryGameTests {
    private static final int FIND = 0, REFERENCE = 1, RESULT = 2;
    private static final String KEY = "menu.realistic_worldgen.prospector.";

    private static ProspectorMenu open(GameTestHelper test, ServerPlayer player, BlockPos pos) {
        var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(-0.5, 0, 0), Direction.WEST, pos, false);
        player.gameMode.useItemOn(player, test.getLevel(), player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
        test.assertTrue(player.containerMenu instanceof ProspectorMenu m && m.stillValid(player)
                && m.getCarried().isEmpty() && !m.getSlot(FIND).hasItem() && !m.getSlot(REFERENCE).hasItem(),
                "Expected an empty working table");
        return (ProspectorMenu) player.containerMenu;
    }

    private static void move(GameTestHelper test, ServerPlayer player, int index, int target) {
        var menu = player.containerMenu;
        var bag = player.getInventory();
        var before = bag.getItem(index).copy();
        test.assertTrue(!before.isEmpty() && !menu.getSlot(target).hasItem(), "Bad tray input");
        menu.clicked(menu.findSlot(bag, index).orElseThrow(), 0, ContainerInput.QUICK_MOVE, player);
        test.assertTrue(ItemStack.matches(before.copyWithCount(1), menu.getSlot(target).getItem())
                && ItemStack.matches(before.copyWithCount(before.getCount() - 1), bag.getItem(index))
                && menu.getCarried().isEmpty(), "Expected a single retained sample or reference");
    }

    private static void assay(GameTestHelper test, ServerPlayer player, ProspectorMenu menu, String response) {
        var grain = menu.getSlot(FIND).getItem().copy();
        test.assertTrue(SampleKnowledge.unknown(player, grain) && menu.canStudy()
                && menu.action().equals(Component.translatable(KEY + "act.assay"))
                && menu.hint(0).equals(Component.empty()), "Assay named a grain before Test");
        player.connection.handleContainerButtonClick(
                new ServerboundContainerButtonClickPacket(menu.containerId, ProspectorMenu.STUDY));
        test.assertTrue(!SampleKnowledge.unknown(player, grain) && menu.hint().equals(Component.translatable(KEY + response))
                && ItemStack.matches(grain, menu.getSlot(FIND).getItem()) && !menu.getSlot(RESULT).hasItem()
                && menu.getCarried().isEmpty(), "Test must identify the grain without changing it or giving a chart");
    }

    @GameTest public void nuggetsStayQuietUntilTested(GameTestHelper test) {
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        test.getLevel().setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        test.getLevel().setBlockAndUpdate(pos.west().below(), Blocks.STONE.defaultBlockState());
        test.getLevel().setBlockAndUpdate(pos, ProspectorContent.TABLE.defaultBlockState());
        var owner = test.makeMockServerPlayerInLevel();
        var other = test.makeMockServerPlayerInLevel();
        owner.setGameMode(GameType.SURVIVAL);
        owner.snapTo(Vec3.atBottomCenterOf(pos.west()));
        var bag = owner.getInventory();
        bag.clearContent();
        test.assertTrue(!owner.hasInfiniteMaterials() && SampleKnowledge.known(owner).isEmpty()
                && SampleKnowledge.known(other).isEmpty(), "Expected fresh personal knowledge");

        var nuggets = List.of(NewOreItems.SILVER_NUGGET, Items.GOLD_NUGGET, NewOreItems.CHROMIUM_NUGGET,
                Items.COPPER_NUGGET, Items.IRON_NUGGET, NewOreItems.TIN_NUGGET, NewOreItems.LEAD_NUGGET,
                NewOreItems.ZINC_NUGGET, NewOreItems.PLATINUM_NUGGET, NewOreItems.BRONZE_NUGGET, NewOreItems.GALLIUM_NUGGET);
        var menu = open(test, owner, pos);
        for (int i = 0; i < nuggets.size(); i++) {
            var grain = new ItemStack(nuggets.get(i), 2);
            bag.setItem(9 + i, grain.copy());
            move(test, owner, 9 + i, FIND);
            test.assertTrue(SampleKnowledge.unknown(owner, grain) && !menu.canStudy()
                    && menu.hint().equals(Component.empty()) && menu.hint(18).equals(Component.empty())
                    && !menu.clickMenuButton(owner, ProspectorMenu.STUDY), "Disclosure on insertion of " + grain);
            menu.clicked(FIND, 0, ContainerInput.QUICK_MOVE, owner);
            test.assertTrue(ItemStack.matches(grain, bag.getItem(9 + i)) && !menu.getSlot(FIND).hasItem(),
                    "Grain changed during inspection");
        }
        move(test, owner, 9, FIND);
        int gold = menu.findSlot(bag, 10).orElseThrow();
        menu.clicked(gold, 0, ContainerInput.QUICK_MOVE, owner);
        test.assertTrue(!menu.getSlot(REFERENCE).hasItem(), "Shift-click revealed the gold and silver pairing");
        menu.clicked(gold, 0, ContainerInput.PICKUP, owner);
        menu.clicked(REFERENCE, 1, ContainerInput.PICKUP, owner);
        menu.clicked(gold, 0, ContainerInput.PICKUP, owner);
        test.assertTrue(menu.getSlot(REFERENCE).getItem().is(Items.GOLD_NUGGET) && menu.getCarried().isEmpty()
                && !menu.canStudy() && !menu.clickMenuButton(owner, ProspectorMenu.STUDY)
                && menu.hint().equals(Component.empty()) && SampleKnowledge.known(owner).isEmpty(),
                "A manual comparison identified an untested nugget");
        menu.clicked(REFERENCE, 0, ContainerInput.QUICK_MOVE, owner);
        bag.setItem(20, new ItemStack(Items.FLINT, 2));
        move(test, owner, 20, REFERENCE);
        assay(test, owner, menu, "tested");
        var raw = new ItemStack(NewOreItems.RAW_SILVER);
        test.assertTrue(SampleKnowledge.known(owner).equals(Set.of("silver")) && !SampleKnowledge.unknown(owner, raw)
                && SampleKnowledge.unknown(other, raw) && !menu.canStudy(), "Silver family or ownership drift");
        owner.closeContainer();
        test.assertTrue(bag.countItem(Items.FLINT) == 2 && bag.countItem(Items.WRITTEN_BOOK) == 0,
                "Flint assay consumed flint or created a free guide");

        var bind = open(test, owner, pos);
        bag.setItem(21, new ItemStack(Items.BOOK, 2));
        move(test, owner, 10, FIND);
        move(test, owner, 21, REFERENCE);
        assay(test, owner, bind, "recorded");
        var guide = bind.getSlot(REFERENCE).getItem().copy();
        var pages = ProspectorGuide.read(guide);
        test.assertTrue(pages != null && pages.samples().equals(Set.of(ProspectorGuide.Entry.SILVER, ProspectorGuide.Entry.GOLD))
                && pages.other().isEmpty() && !SampleKnowledge.unknown(owner, new ItemStack(GoldPanContent.GOLD_FLAKE)),
                "Missing earlier silver page or shared gold family");
        owner.closeContainer();

        var amend = open(test, owner, pos);
        move(test, owner, 11, FIND);
        move(test, owner, bag.findSlotMatchingItem(guide), REFERENCE);
        assay(test, owner, amend, "recorded");
        var ops = test.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var saved = ItemStack.CODEC.encodeStart(ops, amend.getSlot(REFERENCE).getItem()).getOrThrow();
        var revised = ProspectorGuide.read(ItemStack.CODEC.parse(ops, saved).getOrThrow());
        test.assertTrue(revised != null && revised.samples().equals(pages.samples()) && revised.finds().isEmpty()
                && revised.other().equals(Set.of("chromium_nugget")) && revised.matches() == 0 && revised.pairs() == 0
                && SampleKnowledge.unknown(owner, new ItemStack(NewOreItems.RAW_CHROMITE))
                && SampleKnowledge.known(owner).equals(Set.of("silver", "gold", "chromium_nugget")),
                "Refined chromium credited an ore or lost a page");
        owner.closeContainer();
        for (var nugget : nuggets)
            test.assertTrue(bag.countItem(nugget) == 2 && SampleKnowledge.unknown(other, new ItemStack(nugget)),
                    "Lost, duplicated or shared a grain");
        test.assertTrue(bag.countItem(Items.BOOK) == 1 && bag.countItem(Items.WRITTEN_BOOK) == 1
                && bag.countItem(Items.FLINT) == 2, "Wrong cost for one updated guide");
        bag.clearContent();
        test.succeed();
    }

    @GameTest public void paidChartAndStudyInputsReturnBeforeLogoutSave(GameTestHelper test) {
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        var level = test.getLevel();
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos.west().below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos, ProspectorContent.TABLE.defaultBlockState());
        var owner = test.makeMockServerPlayerInLevel();
        owner.setGameMode(GameType.SURVIVAL);
        owner.snapTo(Vec3.atBottomCenterOf(pos.west()));
        var bag = owner.getInventory();
        bag.clearContent();
        var menu = open(test, owner, pos);
        bag.setItem(0, new ItemStack(Items.EMERALD, ProspectorOrders.price(0)));
        bag.setItem(1, new ItemStack(Items.COMPASS));
        menu.getSlot(FIND).set(new ItemStack(Items.IRON_NUGGET));
        menu.getSlot(REFERENCE).set(new ItemStack(Items.FLINT));
        var target = new MineralSurvey.Find(ProspectorGuide.ALL.getFirst().ore, new BlockPos(-4800, 80, 5600), 9);
        var draft = new ProspectorOrders.Draft(target, new byte[128 * 128]);
        var paid = ProspectorOrders.complete(bag, 0, draft, (x,z) -> null, () -> true,
                data -> new net.minecraft.world.level.saveddata.maps.MapId(8102));
        test.assertTrue(bag.isEmpty() && paid.chart().is(Items.FILLED_MAP), "Expected one paid chart");
        var expected = paid.chart().copy();
        menu.getSlot(RESULT).set(paid.chart());

        owner.disconnect();
        test.assertTrue(owner.hasDisconnected() && owner.containerMenu == owner.inventoryMenu
                && menu.getSlot(RESULT).getItem().isEmpty(), "Table must close before player save");
        menu.removed(owner);
        test.assertTrue(bag.countItem(Items.IRON_NUGGET) == 1 && bag.countItem(Items.FLINT) == 1
                && bag.countItem(Items.FILLED_MAP) == 1 && bag.countItem(Items.EMERALD) == 0
                && bag.countItem(Items.COMPASS) == 0
                && bag.getNonEquipmentItems().stream().anyMatch(item -> ItemStack.matches(expected, item)),
                "Expected original chart, no duplicate, no refund, both study inputs");
        bag.clearContent();
        test.succeed();
    }
}
