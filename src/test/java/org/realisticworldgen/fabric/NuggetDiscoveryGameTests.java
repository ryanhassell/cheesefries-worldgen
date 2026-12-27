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
import net.minecraft.world.InteractionResult;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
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

    private static void readFace(GameTestHelper test, ServerPlayer reader, BlockPos pos, ItemStack grain,
                                 boolean sneak, boolean plain, boolean accepted) {
        var hand = InteractionHand.MAIN_HAND;
        var lens = new ItemStack(GoldPanContent.HAND_LENS);
        reader.setItemInHand(hand, lens);
        reader.setItemInHand(InteractionHand.OFF_HAND, grain.copy());
        reader.setShiftKeyDown(sneak);
        reader.snapTo(Vec3.atBottomCenterOf(pos.north(2).below()), 0, 0);
        // On the first tick pick() uses the head, which the mock player may still have facing spawn.
        reader.setYHeadRot(0);
        var ray = reader.pick(reader.blockInteractionRange(), 1, false);
        var hit = LensCue.first(pos, ray);
        test.assertTrue(hit != null && hit.getDirection() == Direction.NORTH,
                "Expected the north face of " + pos + " but hit " + ray.getType() + " at " + ray.getLocation());
        test.assertTrue(HandLensItem.observationOnly(reader, reader.isShiftKeyDown(), reader.getOffhandItem()) == plain,
                "Wrong reference route for this reader");
        var timers = reader.getCooldowns();
        var context = new UseOnContext(reader, hand, hit);
        var result = lens.useOn(context);
        test.assertTrue(result.consumesAction() == accepted && timers.isOnCooldown(lens) == accepted,
                "Unexpected lens action or cooldown");
        if (accepted) {
            test.assertTrue(lens.useOn(context) == InteractionResult.PASS, "Repeated a reading during cooldown");
            timers.removeCooldown(timers.getCooldownGroup(lens));
        }
        test.assertTrue(ItemStack.matches(grain, reader.getOffhandItem()) && FieldSurvey.read(lens) == null,
                "A bare face consumed the reference or started a field pair");
        reader.setShiftKeyDown(false);
    }

    @GameTest public void lensUsesReadersOwnAssay(GameTestHelper test) {
        var level = test.getLevel();
        var face = test.absolutePos(new BlockPos(3, 3, 3));
        var table = face.below();
        for (int z = 0; z <= 2; z++) level.setBlockAndUpdate(table.north(z).below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(table, ProspectorContent.TABLE.defaultBlockState());
        var owner = test.makeMockServerPlayerInLevel();
        var peer = test.makeMockServerPlayerInLevel();
        owner.setGameMode(GameType.SURVIVAL);
        peer.setGameMode(GameType.SURVIVAL);
        owner.snapTo(Vec3.atBottomCenterOf(table.north()));
        var bag = owner.getInventory();
        bag.clearContent();
        bag.setItem(9, new ItemStack(Items.COPPER_NUGGET, 2));
        bag.setItem(10, new ItemStack(Items.FLINT, 2));
        var menu = open(test, owner, table);
        move(test, owner, 9, FIND);
        move(test, owner, 10, REFERENCE);
        assay(test, owner, menu, "tested");
        owner.closeContainer();

        // A fixture face without a placement mark makes accidental site credit observable.
        level.setBlockAndUpdate(table, Blocks.STONE.defaultBlockState());
        var iron = Blocks.IRON_ORE.defaultBlockState();
        level.setBlockAndUpdate(face, iron);
        var copper = new ItemStack(Items.COPPER_NUGGET);
        test.assertTrue(!SampleKnowledge.unknown(owner, copper) && SampleKnowledge.unknown(peer, copper),
                "The table failed to keep the assay personal");
        for (var item : List.of(Items.COPPER_NUGGET, Items.IRON_NUGGET, Items.GOLD_NUGGET))
            readFace(test, peer, face, new ItemStack(item), false, true, true);
        readFace(test, owner, face, new ItemStack(Items.IRON_NUGGET), false, true, true);
        test.assertTrue(HandLensItem.observe(iron, ItemStack.EMPTY, page -> {}) == LensCue.Tier.CLEAR
                && OutcropCheck.equipped(InteractionHand.MAIN_HAND, false, false, copper, iron)
                && HandLensItem.comparison(OutcropCheck.inspect(level, face, iron, copper), LensCue.Tier.CLEAR)
                        == LensCue.Tier.NEUTRAL, "Expected ordinary face and known mismatch to differ");
        // Some test players report creative even after changing the controller to Survival.
        readFace(test, owner, face, copper, false, false, !owner.isCreative() && level.dimension() == Level.OVERWORLD);
        test.assertTrue(MineralDiscoveries.history(owner).sites().isEmpty()
                && MineralDiscoveries.history(peer).sites().isEmpty(), "Comparison credited a site");
        readFace(test, peer, face, copper, true, false, true);
        test.assertTrue(MineralDiscoveries.history(peer).sites().equals(List.of(new ProspectingLog.Site(
                "iron", level.dimension().identifier().toString(), face.getX(), face.getZ())))
                && MineralDiscoveries.history(owner).sites().isEmpty()
                && SampleKnowledge.known(peer).isEmpty() && SampleKnowledge.known(owner).equals(Set.of("copper")),
                "Sneaking must inspect the face without teaching either player a family");
        test.succeed();
    }

    @GameTest public void indicatorExclusionsStayLocal(GameTestHelper test) {
        var level = test.getLevel();
        var at = test.absolutePos(new BlockPos(3, 2, 3));
        var ore = (at.getX() & 15) == 15 ? at.west() : at.east();
        var chunk = level.getChunkSource().getChunkNow(at.getX() >> 4, at.getZ() >> 4);
        test.assertTrue(chunk != null && !MineralDiscoveries.wasPlaced(chunk, at.asLong())
                && !MineralDiscoveries.wasPlaced(chunk, ore.asLong()), "Expected fresh cells in one loaded chunk");
        level.setBlockAndUpdate(at.below(), Blocks.DIRT.defaultBlockState());
        level.setBlockAndUpdate(ore.below(), Blocks.STONE.defaultBlockState());
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.snapTo(Vec3.atBottomCenterOf(at.north(2)));
        var stack = new ItemStack(Items.IRON_ORE);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(ore), Direction.UP, ore.below(), false);
        stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
        test.assertTrue(chunk.getBlockState(ore).is(Blocks.IRON_ORE) && MineralDiscoveries.wasPlaced(chunk, ore.asLong()),
                "Real ore placement did not establish the independent exclusion");

        var planet = level.dimension() == Level.OVERWORLD
                && level.getChunkSource().getGenerator() instanceof PlanetChunkGenerator;
        var lens = new ItemStack(GoldPanContent.HAND_LENS);
        player.setItemInHand(InteractionHand.MAIN_HAND, lens);
        player.setShiftKeyDown(true);
        var milk = IndicatorFlowers.block(SurfaceProspecting.Flower.MILKVETCH);
        var violet = IndicatorFlowers.block(SurfaceProspecting.Flower.VIOLET);
        var copper = IndicatorFlowers.block(SurfaceProspecting.Flower.COPPER);
        var alyssum = IndicatorFlowers.block(SurfaceProspecting.Flower.ALYSSUM);
        for (var next : List.of(milk, violet, Blocks.POPPY, alyssum, copper, Blocks.AIR)) {
            var old = chunk.getBlockState(at);
            boolean marked = MineralDiscoveries.wasPlaced(chunk, at.asLong());
            level.setBlockAndUpdate(at, next.defaultBlockState());
            var placed = chunk.getBlockState(at);
            test.assertTrue(placed.is(next), "Unexpected plant state after swap");
            // Flat GameTests cannot enter the Planet-only injection. Drive its handler on the
            // actual changed chunk in that case only. Never repair a failed Planet hook here.
            if (!planet) {
                test.assertTrue(MineralDiscoveries.wasPlaced(chunk, at.asLong()) == marked,
                        "Planet hook changed a non-Planet chunk");
                MineralDiscoveries.changedIndicator(chunk, at, old, placed);
            }
            boolean sign = next != Blocks.POPPY && next != Blocks.AIR;
            test.assertTrue(MineralDiscoveries.wasPlaced(chunk, at.asLong()) == sign
                    && MineralDiscoveries.wasPlaced(chunk, ore.asLong()), "Wrong exclusion after " + next);
            if (sign) {
                // The same state is a valid sign before the server's provenance check.
                var control = lens.copy();
                FieldSurvey.inspect(control, at, placed, null,
                        o -> { throw new AssertionError("Flower checked geology"); },
                        o -> { throw new AssertionError("Flower awarded credit"); });
                test.assertTrue(FieldSurvey.read(control) != null
                        && FieldSurvey.read(control).first().clue() == FieldSurvey.Clue.of(placed),
                        "Unfiltered flower was not recognized");
                var answer = FieldSurvey.inspect(player, lens, at, placed, null);
                test.assertTrue((planet ? answer == null : FieldSurvey.text("unsupported").equals(answer))
                        && FieldSurvey.read(lens) == null, "Garden specimen entered the survey");
            }
        }
        var prior = chunk.getBlockState(ore);
        level.setBlockAndUpdate(ore, Blocks.AIR.defaultBlockState());
        MineralDiscoveries.specimen(player, ore, prior, true);
        test.assertTrue(!MineralDiscoveries.wasPlaced(chunk, ore.asLong())
                && MineralDiscoveries.history(player).sites().isEmpty(), "Removed decoy retained a mark or gave credit");
        test.succeed();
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
