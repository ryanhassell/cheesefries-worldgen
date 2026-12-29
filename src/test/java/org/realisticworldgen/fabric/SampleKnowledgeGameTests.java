package org.realisticworldgen.fabric;

import java.util.Set;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** The production block, menus, inventory and personal Fabric attachments in an isolated GameTest. */
public final class SampleKnowledgeGameTests {
    private static final int FIND = 0, REFERENCE = 1, RESULT = 2;
    private static final String KEY = "menu.realistic_worldgen.prospector.";

    private static BlockPos table(GameTestHelper test) {
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        for (var stand : new BlockPos[]{pos, pos.east(), pos.west()})
            test.getLevel().setBlockAndUpdate(stand.below(), Blocks.STONE.defaultBlockState());
        test.getLevel().setBlockAndUpdate(pos, ProspectorContent.TABLE.defaultBlockState());
        return pos;
    }

    private static ServerPlayer player(GameTestHelper test, BlockPos stand) {
        var p = test.makeMockServerPlayerInLevel();
        p.setGameMode(GameType.SURVIVAL);
        p.snapTo(Vec3.atBottomCenterOf(stand));
        p.getInventory().clearContent();
        // The helper overrides gameMode() itself. Exercise the real controller and finite inventory.
        test.assertTrue(p.gameMode.getGameModeForPlayer() == GameType.SURVIVAL && !p.hasInfiniteMaterials()
                && !p.hasDisconnected() && SampleKnowledge.known(p).isEmpty(), "Fresh connected player");
        return p;
    }

    private static ProspectorMenu open(GameTestHelper test, ServerPlayer p, BlockPos pos) {
        var face = p.getX() < pos.getX() ? Direction.WEST : Direction.EAST;
        var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(face.getStepX() * 0.5, 0, 0), face, pos, false);
        p.gameMode.useItemOn(p, test.getLevel(), p.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
        test.assertTrue(p.containerMenu instanceof ProspectorMenu m && m.stillValid(p) && m.count() == 19
                && m.getCarried().isEmpty() && !m.getSlot(FIND).hasItem() && !m.getSlot(REFERENCE).hasItem()
                && !m.getSlot(RESULT).hasItem(), "Expected a clean personal menu at the table");
        return (ProspectorMenu) p.containerMenu;
    }

    private static void shift(GameTestHelper test, ServerPlayer p, int index, int target) {
        var menu = p.containerMenu;
        var bag = p.getInventory();
        var before = bag.getItem(index).copy();
        test.assertTrue(!before.isEmpty() && !menu.getSlot(target).hasItem(), "Missing input or occupied tray");
        menu.clicked(menu.findSlot(bag, index).orElseThrow(), 0, ContainerInput.QUICK_MOVE, p);
        test.assertTrue(ItemStack.matches(before.copyWithCount(1), menu.getSlot(target).getItem())
                && ItemStack.matches(before.copyWithCount(before.getCount() - 1), bag.getItem(index))
                && menu.getCarried().isEmpty(), "Shift-click must move exactly one to tray " + target);
    }

    private static void click(ServerPlayer p, int slot) {
        p.containerMenu.clicked(slot, 0, ContainerInput.PICKUP, p);
    }

    private static void rejected(GameTestHelper test, ServerPlayer p, String why) {
        var m = (ProspectorMenu) p.containerMenu;
        var first = m.getSlot(FIND).getItem().copy();
        var second = m.getSlot(REFERENCE).getItem().copy();
        var cursor = m.getCarried().copy();
        var known = SampleKnowledge.known(p);
        test.assertTrue(!m.canStudy() && !m.clickMenuButton(p, ProspectorMenu.STUDY)
                && !m.getSlot(RESULT).hasItem() && known.equals(SampleKnowledge.known(p))
                && ItemStack.matches(first, m.getSlot(FIND).getItem())
                && ItemStack.matches(second, m.getSlot(REFERENCE).getItem())
                && ItemStack.matches(cursor, m.getCarried()), "Rejected action changed state: " + why);
    }

    private static void submit(GameTestHelper test, ServerPlayer p, String action) {
        var m = (ProspectorMenu) p.containerMenu;
        var specimen = m.getSlot(FIND).getItem().copy();
        test.assertTrue(m.canStudy() && m.action().equals(Component.translatable(KEY + "act." + action))
                && m.hint(0).equals(Component.empty()), "Unexpected pre-test action or disclosure: " + action);
        p.connection.handleContainerButtonClick(new ServerboundContainerButtonClickPacket(m.containerId, ProspectorMenu.STUDY));
        test.assertTrue(m.getCarried().isEmpty() && !m.getSlot(RESULT).hasItem()
                && ItemStack.matches(specimen, m.getSlot(FIND).getItem()), "Lost sample or paid result from study");
    }

    // Inspect the actual save output in memory. Do not create a second server entity with the same UUID.
    private static void saved(GameTestHelper test, ServerPlayer p, Set<String> expected) {
        var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, test.getLevel().registryAccess());
        p.saveWithoutId(out);
        var value = out.buildResult().getCompoundOrEmpty(AttachmentTarget.NBT_ATTACHMENT_KEY)
                .get("realistic_worldgen:sample_knowledge");
        test.assertTrue(SampleKnowledge.known(p).equals(expected) && (expected.isEmpty() ? value == null
                : value != null && SampleKnowledge.CODEC.parse(NbtOps.INSTANCE, value).getOrThrow().equals(expected)),
                "Player or persistent discoveries differ from " + expected);
    }

    private static ItemStack roundTrip(GameTestHelper test, ItemStack book) {
        var ops = test.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var data = ItemStack.CODEC.encodeStart(ops, book).getOrThrow();
        var loaded = ItemStack.CODEC.parse(ops, data).getOrThrow();
        test.assertTrue(ItemStack.matches(book, loaded) && ProspectorGuide.marked(loaded)
                && ProspectorGuide.read(loaded) != null, "Unreadable guide after save");
        return loaded;
    }

    @GameTest public void minedBauxiteKeepsItsOwnFieldNotes(GameTestHelper test) {
        var pos = table(test);
        var miner = player(test, pos.west());
        var visitor = player(test, pos.east());
        var at = pos.west().north();
        var block = new ItemStack(LateriteContent.BAUXITE);
        var level = test.getLevel();
        level.setBlockAndUpdate(at, LateriteContent.BAUXITE.defaultBlockState());
        miner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_PICKAXE));
        test.assertTrue(miner.gameMode.destroyBlock(at), "Iron pickaxe failed to mine the streaked clay");
        var drops = level.getEntitiesOfClass(ItemEntity.class, miner.getBoundingBox().inflate(1.5));
        test.assertTrue(drops.size() == 1 && ItemStack.matches(drops.getFirst().getItem(),
                new ItemStack(NewOreItems.RAW_BAUXITE)), "One seam block should give one raw sample");
        var sample = drops.getFirst().getItem().copy();
        drops.getFirst().discard();
        test.assertTrue(SampleKnowledge.unknown(miner, sample) && SampleKnowledge.unknown(miner, block),
                "Mining revealed the mineral before testing");
        var bag = miner.getInventory();
        bag.setItem(9, sample.copy());
        bag.setItem(10, new ItemStack(Items.FLINT));
        bag.setItem(11, new ItemStack(Items.BOOK));
        var menu = open(test, miner, pos);
        shift(test, miner, 9, FIND);
        rejected(test, miner, "freshly mined sample alone");
        shift(test, miner, 10, REFERENCE);
        submit(test, miner, "assay");
        saved(test, miner, Set.of("raw_bauxite"));
        test.assertTrue(!SampleKnowledge.unknown(miner, sample) && !SampleKnowledge.unknown(miner, block)
                && SampleKnowledge.unknown(miner, new ItemStack(Items.IRON_NUGGET))
                && SampleKnowledge.unknown(miner, new ItemStack(NewOreItems.GALLIUM_NUGGET)),
                "Assay should link the ore and drop, leaving both furnace products unknown");
        menu.clicked(FIND, 0, ContainerInput.QUICK_MOVE, miner);
        menu.clicked(REFERENCE, 0, ContainerInput.QUICK_MOVE, miner);
        shift(test, miner, 11, REFERENCE);
        // The same menu ignores duplicate study packets during the five-tick cooldown.
        test.assertTrue(!menu.clickMenuButton(miner, ProspectorMenu.STUDY)
                && menu.getSlot(REFERENCE).getItem().is(Items.BOOK), "Same-tick repeat bound a book");
        test.runAfterDelay(6, () -> {
            submit(test, miner, "record");
            var notes = ProspectorGuide.read(roundTrip(test, menu.getSlot(REFERENCE).getItem()));
            test.assertTrue(notes.other().equals(Set.of("raw_bauxite")) && notes.samples().isEmpty()
                    && notes.finds().isEmpty() && notes.pairs() == 0 && notes.matches() == 0,
                    "The field guide invented a metal, host or byproduct");
            miner.closeContainer();
            test.assertTrue(bag.countItem(NewOreItems.RAW_BAUXITE) == 1 && bag.countItem(Items.FLINT) == 1
                    && bag.countItem(Items.WRITTEN_BOOK) == 1 && bag.countItem(Items.BOOK) == 0,
                    "Assay or binding changed the wrong supplies");
            saved(test, visitor, Set.of());
            test.assertTrue(SampleKnowledge.unknown(visitor, sample) && SampleKnowledge.unknown(visitor, block),
                    "The neighboring player learned another player's discovery");
            test.succeed();
        });
    }

    @GameTest public void bauxiteBlastingFollowsBothPersonalTests(GameTestHelper test) {
        var pos = table(test);
        var key = SampleKnowledge.BAUXITE_BLAST;
        var recipe = test.getLevel().getServer().getRecipeManager().byKey(key).orElseThrow();
        var records = Set.of("raw_bauxite", "iron");
        for (boolean ironFirst : new boolean[]{false, true}) {
            var p = player(test, ironFirst ? pos.east() : pos.west());
            var first = ironFirst ? "iron" : "raw_bauxite";
            test.assertTrue(SampleKnowledge.learn(p, first), "First discovery");
            var bag = p.getInventory();
            bag.setItem(9, new ItemStack(ironFirst ? NewOreItems.RAW_BAUXITE : Items.IRON_NUGGET));
            bag.setItem(10, new ItemStack(Items.FLINT));
            bag.setItem(11, GuideDiscoveries.merge(new ItemStack(Items.BOOK), records));
            SampleKnowledge.unlockBauxiteBlast(p);
            test.assertTrue(!p.getRecipeBook().contains(key) && SampleKnowledge.unknown(p, bag.getItem(9)),
                    "An untested sample or a borrowed guide taught the recipe");
            open(test, p, pos);
            shift(test, p, 9, FIND);
            shift(test, p, 10, REFERENCE);
            submit(test, p, "assay");
            p.closeContainer();
            test.assertTrue(p.getRecipeBook().contains(key), "Missing blast recipe after testing both materials");
            p.resetRecipes(java.util.List.of(recipe));
            test.assertTrue(!p.getRecipeBook().contains(key), "Expected an older record without this recipe");
            SampleKnowledge.unlockBauxiteBlast(p);
            SampleKnowledge.unlockBauxiteBlast(p);
            test.assertTrue(p.getRecipeBook().contains(key), "Join did not restore the recipe");
            saved(test, p, records);
        }
        test.succeed();
    }

    @GameTest public void bronzeRecoveryFollowsPersonalDiscovery(GameTestHelper test) {
        var pos = table(test);
        var owner = player(test, pos.west());
        var reader = player(test, pos.east());
        var key = SampleKnowledge.BRONZE_RECOVERY;
        var recipe = test.getLevel().getServer().getRecipeManager().byKey(key).orElseThrow();
        var bag = owner.getInventory();
        bag.setItem(9, new ItemStack(NewOreItems.BRONZE_NUGGET, 9));
        bag.setItem(10, new ItemStack(Items.BOOK));
        var menu = open(test, owner, pos);
        shift(test, owner, 9, FIND);
        shift(test, owner, 10, REFERENCE);
        test.assertTrue(!owner.getRecipeBook().contains(key) && SampleKnowledge.unknown(owner, bag.getItem(9)),
                "Holding nine unidentified nuggets taught the recipe");
        submit(test, owner, "assay");
        var guide = roundTrip(test, menu.getSlot(REFERENCE).getItem());
        owner.closeContainer();
        test.assertTrue(owner.getRecipeBook().contains(key) && bag.countItem(NewOreItems.BRONZE_NUGGET) == 9
                && ProspectorGuide.read(guide).other().equals(Set.of("bronze_nugget")), "Missing recipe, page or sample");
        reader.getInventory().setItem(9, guide);
        SampleKnowledge.unlockBronzeRecovery(reader);
        test.assertTrue(!reader.getRecipeBook().contains(key)
                && SampleKnowledge.unknown(reader, new ItemStack(NewOreItems.BRONZE_NUGGET)),
                "Another player's page taught the recipe");
        owner.resetRecipes(java.util.List.of(recipe));
        test.assertTrue(!owner.getRecipeBook().contains(key), "Expected an older discovery without this recipe");
        SampleKnowledge.unlockBronzeRecovery(owner);
        SampleKnowledge.unlockBronzeRecovery(owner);
        test.assertTrue(owner.getRecipeBook().contains(key), "Missing personal recovery recipe on return");
        saved(test, owner, Set.of("bronze_nugget"));
        saved(test, reader, Set.of());
        test.succeed();
    }

    @GameTest public void personalAssayAndLaterBinding(GameTestHelper test) {
        var pos = table(test);
        var a = player(test, pos.west());
        var b = player(test, pos.east());
        var first = open(test, a, pos);
        var second = open(test, b, pos);
        test.assertTrue(first != second && !a.getUUID().equals(b.getUUID()), "Shared identity or tray");
        var silver = new ItemStack(NewOreItems.RAW_SILVER);
        silver.set(DataComponents.CUSTOM_NAME, Component.literal("Creek specimen"));
        for (var p : new ServerPlayer[]{a, b}) {
            p.getInventory().setItem(9, silver.copyWithCount(3));
            p.getInventory().setItem(10, new ItemStack(Items.FLINT, 2));
            shift(test, p, 9, FIND);
            rejected(test, p, "sample alone");
        }
        var bag = a.getInventory();
        bag.setItem(11, new ItemStack(Items.RAW_GOLD));
        int gold = first.findSlot(bag, 11).orElseThrow();
        click(a, gold);
        click(a, REFERENCE);
        test.assertTrue(first.getSlot(REFERENCE).getItem().is(Items.RAW_GOLD)
                && first.hint().equals(Component.empty()), "Hidden sample exposed through a metal comparison");
        rejected(test, a, "unidentified silver with gold");
        click(a, REFERENCE);
        click(a, gold);
        shift(test, a, 10, REFERENCE);
        shift(test, b, 10, REFERENCE);
        test.assertTrue(!first.clickMenuButton(b, ProspectorMenu.STUDY), "Foreign player used the owner's tray");
        click(a, gold);
        rejected(test, a, "occupied cursor");
        click(a, gold);
        a.connection.handleContainerButtonClick(new ServerboundContainerButtonClickPacket(
                first.containerId + 1, ProspectorMenu.STUDY));
        test.assertTrue(SampleKnowledge.unknown(a, silver) && SampleKnowledge.unknown(b, silver), "Early identification");
        submit(test, a, "assay");
        test.assertTrue(first.hint().equals(Component.translatable(KEY + "tested"))
                && !first.canStudy() && first.getSlot(REFERENCE).getItem().is(Items.FLINT)
                && second.canStudy() && second.hint().equals(Component.empty())
                && ItemStack.matches(silver, second.getSlot(FIND).getItem())
                && second.getSlot(REFERENCE).getItem().is(Items.FLINT) && SampleKnowledge.unknown(b, silver),
                "Stale classification or result shared across players");
        saved(test, a, Set.of("silver"));
        saved(test, b, Set.of());
        a.closeContainer();
        b.closeContainer();
        for (var p : new ServerPlayer[]{a, b}) {
            var inv = p.getInventory();
            test.assertTrue(ItemStack.matches(silver.copyWithCount(3), inv.getItem(9))
                    && ItemStack.matches(new ItemStack(Items.FLINT, 2), inv.getItem(10))
                    && inv.countItem(Items.WRITTEN_BOOK) == 0, "Assay changed returned stacks or made a free book");
        }
        var comparison = open(test, a, pos);
        shift(test, a, 9, FIND);
        shift(test, a, 11, REFERENCE);
        submit(test, a, "compare");
        test.assertTrue(comparison.hint().getContents() instanceof TranslatableContents line
                && line.getKey().equals(KEY + "metals.signs") && comparison.getSlot(REFERENCE).getItem().is(Items.RAW_GOLD),
                "Known metal comparison did not run");
        saved(test, a, Set.of("silver"));
        a.closeContainer();
        test.assertTrue(bag.countItem(Items.RAW_GOLD) == 1 && bag.countItem(NewOreItems.RAW_SILVER) == 3,
                "Comparison changed the samples");

        var binding = open(test, a, pos);
        rejected(test, a, "knowledge alone");
        bag.setItem(12, new ItemStack(Items.BOOK, 2));
        shift(test, a, 12, REFERENCE);
        submit(test, a, "record");
        var guide = roundTrip(test, binding.getSlot(REFERENCE).getItem());
        var notes = ProspectorGuide.read(guide);
        test.assertTrue(notes.samples().equals(Set.of(ProspectorGuide.Entry.SILVER))
                && notes.matches() == 0 && notes.pairs() == 0, "Later binding invented a host or lost silver");
        rejected(test, a, "repeat binding");
        binding.clicked(REFERENCE, 0, ContainerInput.QUICK_MOVE, a);
        a.closeContainer();
        test.assertTrue(bag.countItem(Items.BOOK) == 1 && bag.countItem(Items.WRITTEN_BOOK) == 1,
                "Binding must replace a single plain book");
        int slot = bag.findSlotMatchingItem(guide);
        test.assertTrue(slot >= 0, "Written guide missing on return");
        var borrowed = bag.removeItemNoUpdate(slot);
        var friend = open(test, b, pos);
        b.getInventory().setItem(12, borrowed);
        shift(test, b, 12, REFERENCE);
        rejected(test, b, "borrowed guide");
        b.getInventory().setItem(13, new ItemStack(FieldMinerals.PENTLANDITE));
        shift(test, b, 13, FIND);
        submit(test, b, "assay");
        var amended = ProspectorGuide.read(roundTrip(test, friend.getSlot(REFERENCE).getItem()));
        test.assertTrue(amended.samples().equals(notes.samples()) && amended.finds().equals(Set.of(ProspectorGuide.Supplement.PENTLANDITE))
                && amended.matches() == 0 && SampleKnowledge.unknown(b, silver), "Borrowed page identified a sample");
        b.closeContainer();
        saved(test, a, Set.of("silver"));
        saved(test, b, Set.of("pentlandite"));
        test.assertTrue(b.getInventory().countItem(FieldMinerals.PENTLANDITE) == 1
                && b.getInventory().countItem(Items.WRITTEN_BOOK) == 1, "Book assay cost or duplicate");
        a.getInventory().clearContent();
        b.getInventory().clearContent();
        test.succeed();
    }

    @GameTest public void occupiedHandsAndOldPages(GameTestHelper test) {
        var pos = table(test);
        var p = player(test, pos.west());
        var bag = p.getInventory();
        // A v1 book from before personal knowledge. Two pages, neither yet matched to calcite.
        var gold = ProspectorGuide.study(new ItemStack(Items.RAW_GOLD), new ItemStack(Items.BOOK)).replacement();
        var old = ProspectorGuide.study(new ItemStack(NewOreItems.RAW_SILVER), gold).replacement();
        old.set(DataComponents.CUSTOM_NAME, Component.literal("West claim"));
        var compare = open(test, p, pos);
        bag.setItem(9, new ItemStack(Items.CALCITE));
        bag.setItem(10, roundTrip(test, old));
        shift(test, p, 9, FIND);
        shift(test, p, 10, REFERENCE);
        submit(test, p, "record");
        var matched = roundTrip(test, compare.getSlot(REFERENCE).getItem());
        test.assertTrue(ProspectorGuide.read(matched).pairs() == 1, "Calcite did not complete the existing pair");
        saved(test, p, Set.of());
        p.closeContainer();
        int slot = bag.findSlotMatchingItem(matched);
        test.assertTrue(slot >= 0 && bag.countItem(Items.CALCITE) == 1, "Missing book or comparison rock");
        p.setItemInHand(InteractionHand.OFF_HAND, bag.removeItemNoUpdate(slot));
        var specimen = new ItemStack(AdditionalMinerals.sample("topaz"));
        var menu = open(test, p, pos);
        for (int i = 0; i < bag.getNonEquipmentItems().size(); i++) bag.setItem(i, new ItemStack(Items.STONE, 64));
        bag.setItem(9, specimen.copy());
        bag.setItem(10, new ItemStack(Items.FLINT, 2));
        shift(test, p, 9, FIND);
        shift(test, p, 10, REFERENCE);
        // Occupy the vacated slot as a pickup would. Only the flint can merge on close.
        test.assertTrue(bag.add(new ItemStack(Items.STONE, 64)) && bag.getFreeSlot() < 0
                && p.getMainHandItem().is(Items.STONE) && ItemStack.matches(p.getOffhandItem(), matched),
                "Expected both hands and every normal slot occupied");
        submit(test, p, "assay");
        var refreshed = roundTrip(test, p.getOffhandItem());
        var notes = ProspectorGuide.read(refreshed);
        var before = matched.get(DataComponents.WRITTEN_BOOK_CONTENT).pages();
        var after = refreshed.get(DataComponents.WRITTEN_BOOK_CONTENT).pages();
        test.assertTrue(notes.finds().size() == 1 && notes.finds().contains(ProspectorGuide.specimen(specimen))
                && notes.other().isEmpty() && notes.matches() == 2 && notes.pairs() == 1
                && before.size() == 4 && after.size() == 5 && before.subList(1, 4).equals(after.subList(1, 4))
                && old.get(DataComponents.CUSTOM_NAME).equals(refreshed.get(DataComponents.CUSTOM_NAME)),
                "Offhand update lost prior pages, changed old matches or granted a new one");
        saved(test, p, Set.of("topaz"));
        test.assertTrue(!menu.clickMenuButton(p, ProspectorMenu.STUDY), "Duplicate assay");
        p.closeContainer();
        var drops = test.getLevel().getEntitiesOfClass(ItemEntity.class, p.getBoundingBox().inflate(1.5));
        test.assertTrue(drops.size() == 1 && ItemStack.matches(drops.getFirst().getItem(), specimen)
                && bag.countItem(specimen.getItem()) == 0 && bag.countItem(Items.FLINT) == 2
                && bag.countItem(Items.STONE) == 35 * 64 && ItemStack.matches(p.getOffhandItem(), refreshed)
                && !menu.getSlot(FIND).hasItem() && !menu.getSlot(REFERENCE).hasItem()
                && !menu.clickMenuButton(p, ProspectorMenu.STUDY), "Overflow lost or duplicated an item");
        drops.getFirst().discard();
        bag.clearContent();
        test.succeed();
    }

    @GameTest public void pairedObservationsAreNotTests(GameTestHelper test) {
        var pos = table(test);
        var p = player(test, pos.west());
        var lens = new ItemStack(GoldPanContent.HAND_LENS);
        var bag = p.getInventory();
        // Seed only the field history, through the same writer as the pan.
        FieldSurvey.logPan(lens, new FieldSurvey.Sample(FieldSurvey.Clue.PAN_TIN, 0, 0), Component.empty());
        var menu = open(test, p, pos);
        bag.setItem(9, lens.copy());
        bag.setItem(10, new ItemStack(Items.BOOK));
        shift(test, p, 9, FIND);
        shift(test, p, 10, REFERENCE);
        rejected(test, p, "one pan reading");
        test.assertTrue(menu.hint().equals(Component.empty()), "Single lens note disclosed text");
        p.closeContainer();
        int lensSlot = bag.findSlotMatchingItem(lens);
        int bookSlot = bag.findSlotMatchingItem(new ItemStack(Items.BOOK));
        test.assertTrue(lensSlot >= 0 && bookSlot >= 0, "Rejected study failed to return the kit");
        FieldSurvey.logPan(bag.getItem(lensSlot), new FieldSurvey.Sample(FieldSurvey.Clue.PAN_TIN, 8, 0), Component.empty());
        menu = open(test, p, pos);
        shift(test, p, lensSlot, FIND);
        shift(test, p, bookSlot, REFERENCE);
        var pair = menu.getSlot(FIND).getItem().copy();
        var observations = FieldSurvey.read(pair);
        test.assertTrue(observations != null && observations.river(), "Invalid legacy pair fixture");
        rejected(test, p, "paired pan readings");
        test.assertTrue(menu.hint().equals(Component.empty()) && !ProspectorGuide.canStudy(pair, menu.getSlot(REFERENCE).getItem())
                && SampleKnowledge.unknown(p, new ItemStack(NewOreItems.RAW_TIN)), "Lens became an identification shortcut");
        p.closeContainer();
        test.assertTrue(bag.findSlotMatchingItem(pair) >= 0 && bag.countItem(Items.BOOK) == 1
                && bag.countItem(Items.WRITTEN_BOOK) == 0, "Lens changed or wrote a book");
        saved(test, p, Set.of());

        // The same plain book may be used with a physical sample. The lens stays in the bag.
        var physical = open(test, p, pos);
        int tin = bag.getFreeSlot();
        bag.setItem(tin, new ItemStack(NewOreItems.RAW_TIN));
        shift(test, p, tin, FIND);
        shift(test, p, bag.findSlotMatchingItem(new ItemStack(Items.BOOK)), REFERENCE);
        submit(test, p, "assay");
        var notes = ProspectorGuide.read(roundTrip(test, physical.getSlot(REFERENCE).getItem()));
        test.assertTrue(notes.samples().equals(Set.of(ProspectorGuide.Entry.TIN)) && notes.matches() == 0,
                "Physical test did not record exactly the tin page");
        p.closeContainer();
        saved(test, p, Set.of("tin"));
        test.assertTrue(bag.countItem(Items.WRITTEN_BOOK) == 1 && bag.countItem(NewOreItems.RAW_TIN) == 1
                && bag.countItem(Items.BOOK) == 0 && bag.findSlotMatchingItem(pair) >= 0,
                "New book or earlier evidence lost or duplicated");
        bag.clearContent();
        test.succeed();
    }

    @GameTest public void ridgeRocksTeachOnlyTheReader(GameTestHelper test) {
        var pos = table(test);
        var a = player(test, pos.west());
        var b = player(test, pos.east());
        SampleKnowledge.learn(a, "tin");
        for (var p : java.util.List.of(a, b)) {
            var menu = open(test, p, pos);
            var bag = p.getInventory();
            bag.setItem(9, new ItemStack(TepuiContent.QUARTZITE, 2));
            bag.setItem(10, new ItemStack(GreisenContent.GREISEN, 2));
            shift(test, p, 9, FIND);
            shift(test, p, 10, REFERENCE);
            var other = menu.getSlot(REFERENCE).getItem().copy();
            submit(test, p, "compare");
            String note = p == a ? "rib.tin" : "rib.greisen_seam";
            test.assertTrue(menu.hint().equals(Component.translatable(KEY + note))
                    && ItemStack.matches(other, menu.getSlot(REFERENCE).getItem())
                    && SampleKnowledge.known(p).equals(p == a ? Set.of("tin") : Set.of()),
                    "Ridge comparison spent a rock, granted knowledge or shared notes");
            var delayed = new ProspectorMenu.Report(menu.containerId, menu.hint());
            menu.getSlot(REFERENCE).set(new ItemStack(Items.CALCITE));
            delayed.apply(p);
            test.assertTrue(menu.canStudy() && menu.hint(0).equals(Component.empty()),
                    "Old seam described a different rock pair");
            menu.getSlot(REFERENCE).set(other);
            delayed.apply(p);
            test.assertTrue(menu.hint(0).equals(delayed.line()), "Matching study reply suppressed");
            menu.getSlot(REFERENCE).set(new ItemStack(NewOreItems.RAW_SILVER));
            delayed.apply(p);
            test.assertTrue(menu.hint(0).equals(Component.empty()), "Old seam labelled a hidden sample");
            rejected(test, p, "unidentified second sample on a ridge");
            menu.getSlot(FIND).set(new ItemStack(NewOreItems.RAW_TIN));
            menu.getSlot(REFERENCE).set(new ItemStack(TepuiContent.QUARTZITE));
            if (p == b) rejected(test, p, "unidentified first sample on a ridge");
        }
        test.succeed();
    }

    @GameTest public void bandedRockAndSkarnStayPersonalInEitherOrder(GameTestHelper test) {
        var pos = table(test);
        var reader = player(test, pos.west());
        var visitor = player(test, pos.east());
        SampleKnowledge.learn(reader, "iron");
        for (var p : java.util.List.of(reader, visitor)) {
            var menu = open(test, p, pos);
            var bag = p.getInventory();
            var first = p == reader ? JaspiliteContent.JASPILITE : SpeleoContent.SKARN;
            var second = p == reader ? SpeleoContent.SKARN : JaspiliteContent.JASPILITE;
            bag.setItem(9, new ItemStack(first, 2));
            bag.setItem(10, new ItemStack(second, 2));
            shift(test, p, 9, FIND);
            shift(test, p, 10, REFERENCE);
            submit(test, p, "compare");
            String key = p == reader ? "rib.banded_iron" : "rib.banded_contact";
            test.assertTrue(menu.hint().equals(Component.translatable(KEY + key))
                    && ItemStack.matches(menu.getSlot(REFERENCE).getItem(), new ItemStack(second))
                    && SampleKnowledge.known(p).equals(p == reader ? Set.of("iron") : Set.of()),
                    "Comparison spent a rock or shared a discovery");
            var delayed = new ProspectorMenu.Report(menu.containerId, menu.hint());
            menu.getSlot(REFERENCE).set(new ItemStack(Items.COPPER_NUGGET));
            delayed.apply(p);
            test.assertTrue(menu.hint(0).equals(Component.empty()), "Old contact described an unknown nugget");
            rejected(test, p, "Unknown nugget beside host rock");
        }
        test.succeed();
    }

    @GameTest public void paidSurveyClosesBeforeDeathDrops(GameTestHelper test) {
        var pos = table(test);
        var p = player(test, pos.west());
        var menu = open(test, p, pos);
        var bag = p.getInventory();
        var sample = new ItemStack(Items.GOLD_NUGGET);
        sample.set(DataComponents.CUSTOM_NAME, Component.literal("River specimen"));
        bag.setItem(9, sample.copy());
        bag.setItem(10, new ItemStack(Items.FLINT));
        shift(test, p, 9, FIND);
        shift(test, p, 10, REFERENCE);

        // Use a completed survey fixture so no terrain, async job or real search is needed.
        bag.setItem(11, new ItemStack(Items.EMERALD, ProspectorOrders.price(0)));
        bag.setItem(12, new ItemStack(Items.COMPASS));
        var hit = new MineralSurvey.Find(ProspectorGuide.ALL.getFirst().ore, new BlockPos(33, 80, 40), 7);
        var level = test.getLevel();
        var result = ProspectorOrders.complete(bag, 0, new ProspectorOrders.Draft(hit, new byte[128 * 128]),
                (x, z) -> null, () -> true, data -> {
                    var id = level.getFreeMapId();
                    level.setMapData(id, data);
                    return id;
                });
        var chart = result.chart().copy();
        test.assertTrue(SurveyTable.lead(chart) != null && bag.isEmpty(), "Expected a paid chart");
        menu.getSlot(RESULT).set(result.chart());
        click(p, REFERENCE);
        test.assertTrue(menu.getCarried().is(Items.FLINT), "Expected the flint on the cursor");

        boolean keep = level.getGameRules().get(net.minecraft.world.level.gamerules.GameRules.KEEP_INVENTORY);
        p.setHealth(0);
        p.die(p.damageSources().generic());
        test.assertTrue(p.containerMenu == p.inventoryMenu && menu.getCarried().isEmpty()
                && !menu.getSlot(FIND).hasItem() && !menu.getSlot(RESULT).hasItem(), "Death left the table open");
        var drops = level.getEntitiesOfClass(ItemEntity.class, p.getBoundingBox().inflate(2));
        for (var expected : java.util.List.of(sample, new ItemStack(Items.FLINT), chart)) {
            long dropped = drops.stream().filter(e -> ItemStack.matches(e.getItem(), expected)).count();
            long retained = bag.getNonEquipmentItems().stream().filter(s -> ItemStack.matches(s, expected)).count();
            test.assertTrue(dropped == (keep ? 0 : 1) && retained == (keep ? 1 : 0),
                    "Lost or duplicated a table item on death");
        }
        test.succeed();
    }
}
