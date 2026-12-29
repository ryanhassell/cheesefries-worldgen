package org.realisticworldgen.fabric;

import java.util.Set;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.BrewingStandMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.inventory.HopperMenu;
import net.minecraft.world.inventory.SmithingMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.planet.FluxSlots;
import org.realisticworldgen.planet.Radiation;

/** Disposable in-level tests. Only supply inputs. The world ticks the furnaces and menus deliver the results. */
public final class SampleUseGameTests {
    private static BlockPos site(GameTestHelper test) {
        return test.absolutePos(new BlockPos(3, 2, 3));
    }

    private static ServerPlayer actor(GameTestHelper test) {
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.snapTo(Vec3.atBottomCenterOf(site(test).above()));
        player.getInventory().clearContent();
        known(test, player);
        return player;
    }

    private static void known(GameTestHelper test, ServerPlayer player, String... expected) {
        var found = SampleKnowledge.known(player);
        test.assertTrue(!player.hasDisconnected() && !player.isRemoved() && found.equals(Set.of(expected)),
                "Expected discoveries " + Set.of(expected) + ", got " + found);
    }

    private static AbstractContainerMenu open(GameTestHelper test, ServerPlayer player, BlockPos pos,
                                              Class<? extends AbstractContainerMenu> type) {
        var level = test.getLevel();
        player.snapTo(Vec3.atBottomCenterOf(site(test).above()));
        test.assertTrue(player.openMenu(level.getBlockState(pos).getMenuProvider(level, pos)).isPresent(),
                "Unable to open " + type.getSimpleName());
        var menu = player.containerMenu;
        test.assertTrue(type.isInstance(menu) && menu.stillValid(player) && menu.getCarried().isEmpty(),
                "Wrong or invalid menu " + type.getSimpleName());
        return menu;
    }

    private static void put(GameTestHelper test, ServerPlayer player, int index, Item item) {
        var menu = player.containerMenu;
        test.assertTrue(!menu.getSlot(index).hasItem() && menu.getCarried().isEmpty(), "Occupied input");
        menu.setCarried(new ItemStack(item));
        menu.clicked(index, 0, ContainerInput.PICKUP, player);
        test.assertTrue(menu.getCarried().isEmpty() && menu.getSlot(index).getItem().is(item), "Rejected " + item);
    }

    private static AbstractFurnaceBlockEntity start(GameTestHelper test, boolean blast, Item input, int count) {
        var level = test.getLevel();
        var pos = site(test);
        level.setBlockAndUpdate(pos, (blast ? Blocks.BLAST_FURNACE : Blocks.FURNACE).defaultBlockState());
        var furnace = (AbstractFurnaceBlockEntity) level.getBlockEntity(pos);
        test.assertTrue(furnace.isEmpty(), "Expected fresh furnace");
        test.assertTrue(!furnace.saveWithFullMetadata(level.registryAccess()).contains(SampleBatch.TAG),
                "Saving a fresh furnace must never create evidence");
        furnace.setItem(0, new ItemStack(input, count));
        furnace.setItem(1, new ItemStack(Items.COAL));
        return furnace;
    }

    private static void blockedShift(GameTestHelper test, ServerPlayer player, int index) {
        var menu = player.containerMenu;
        var preview = menu.getSlot(index).getItem().copy();
        test.assertTrue(!preview.isEmpty(), "Missing result before failed shift");
        for (int i = 0; i < 36; i++) player.getInventory().setItem(i, new ItemStack(Items.STONE, 64));
        menu.clicked(index, 0, ContainerInput.QUICK_MOVE, player);
        test.assertTrue(menu.getCarried().isEmpty() && ItemStack.matches(preview, menu.getSlot(index).getItem()),
                "Blocked shift changed result");
        known(test, player);
        player.getInventory().clearContent();
    }

    private static AbstractFurnaceBlockEntity reload(GameTestHelper test, AbstractFurnaceBlockEntity old) {
        var level = test.getLevel();
        var pos = old.getBlockPos();
        var access = level.registryAccess();
        var snapshot = old.saveWithFullMetadata(access);
        test.assertTrue(snapshot.contains(SampleBatch.TAG), "Missing saved evidence");
        var restored = (AbstractFurnaceBlockEntity) BlockEntity.loadStatic(pos, level.getBlockState(pos), snapshot, access);
        test.assertTrue(restored != null && restored.getItem(2) != old.getItem(2)
                && ItemStack.matches(restored.getItem(2), old.getItem(2)), "Result failed to round-trip");
        level.removeBlockEntity(pos);
        level.setBlockEntity(restored);
        test.assertTrue(level.getBlockEntity(pos) == restored, "Restored furnace missing");
        return restored;
    }

    @GameTest(maxTicks = 260)
    public void waitingResultsSurviveFurnaceReload(GameTestHelper test) {
        var lead = start(test, false, NewOreItems.RAW_LEAD, 1);
        var level = test.getLevel();
        var pos = site(test).east();
        level.setBlockAndUpdate(pos, Blocks.BLAST_FURNACE.defaultBlockState());
        var blast = (AbstractFurnaceBlockEntity) level.getBlockEntity(pos);
        blast.setItem(0, new ItemStack(NewOreItems.RAW_CHROMITE));
        blast.setItem(1, new ItemStack(Items.COAL));
        blast.setItem(FluxSlots.FLUX, new ItemStack(NewOreItems.FLUORITE));
        var player = actor(test);
        test.runAfterDelay(225, () -> {
            test.assertTrue(lead.getItem(2).is(NewOreItems.LEAD_INGOT)
                    && blast.getItem(2).is(Items.IRON_NUGGET), "Expected two cooked results");
            boolean spent = blast.getItem(FluxSlots.FLUX).isEmpty();
            var first = reload(test, lead);
            var second = reload(test, blast);
            known(test, player);
            var menu = open(test, player, site(test), FurnaceMenu.class);
            menu.clicked(2, 0, ContainerInput.QUICK_MOVE, player);
            known(test, player, "lead");
            test.assertTrue(player.getInventory().countItem(NewOreItems.LEAD_INGOT) == 1
                    && !first.saveWithFullMetadata(level.registryAccess()).contains(SampleBatch.TAG), "Stale lead evidence");
            player.closeContainer();
            var other = actor(test);
            menu = open(test, other, pos, FluxBlastFurnaceMenu.class);
            known(test, other);
            menu.clicked(2, 0, ContainerInput.PICKUP, other);
            if (spent) known(test, other, "raw_chromite", "fluorite");
            else known(test, other, "raw_chromite");
            known(test, player, "lead");
            test.assertTrue(menu.getCarried().is(Items.IRON_NUGGET) && second.getItem(2).isEmpty()
                    && second.getItem(FluxSlots.BYPRODUCT).is(NewOreItems.CHROMIUM_NUGGET), "Blast delivery after reload");
            other.closeContainer();
            test.succeed();
        });
    }

    @GameTest(maxTicks = 380)
    public void recycledShovelCannotEraseWaitingChromite(GameTestHelper test) {
        var furnace = start(test, true, NewOreItems.RAW_CHROMITE, 1);
        var first = actor(test);
        var second = actor(test);
        test.runAfterDelay(120, () -> {
            test.assertTrue(ItemStack.matches(furnace.getItem(2), new ItemStack(Items.IRON_NUGGET)), "Chromite finished");
            var menu = open(test, first, site(test), FluxBlastFurnaceMenu.class);
            put(test, first, 0, Items.IRON_SHOVEL);
            first.closeContainer();
            known(test, first);
        });
        test.runAfterDelay(340, () -> {
            test.assertTrue(ItemStack.matches(furnace.getItem(2), new ItemStack(Items.IRON_NUGGET, 2)), "Mixed nuggets");
            var restored = reload(test, furnace);
            var menu = open(test, second, site(test), FluxBlastFurnaceMenu.class);
            blockedShift(test, second, 2);
            var bag = second.getInventory();
            bag.setItem(0, new ItemStack(Items.IRON_NUGGET, 62));
            bag.setItem(1, new ItemStack(Items.GOLD_NUGGET, 5));
            menu.clicked(2, 0, ContainerInput.QUICK_MOVE, second);
            known(test, first);
            known(test, second, "raw_chromite");
            test.assertTrue(restored.getItem(2).isEmpty() && !restored.saveWithFullMetadata(test.getLevel().registryAccess())
                    .contains(SampleBatch.TAG) && ItemStack.matches(bag.getItem(0), new ItemStack(Items.IRON_NUGGET, 64))
                    && ItemStack.matches(bag.getItem(1), new ItemStack(Items.GOLD_NUGGET, 5))
                    && SampleKnowledge.unknown(second, bag.getItem(0)) && SampleKnowledge.unknown(second, bag.getItem(1)),
                    "Whole take credits only the input, never the output family or nearby stacks");
            second.closeContainer();
            test.succeed();
        });
    }

    @GameTest(maxTicks = 460)
    public void leadSplitCreditsEachActualTaker(GameTestHelper test) {
        var furnace = start(test, false, NewOreItems.RAW_LEAD, 2);
        var first = actor(test);
        test.runAfterDelay(420, () -> {
            test.assertTrue(furnace.getItem(0).isEmpty()
                    && ItemStack.matches(furnace.getItem(2), new ItemStack(NewOreItems.LEAD_INGOT, 2)), "Two lead smelts");
            var menu = open(test, first, site(test), FurnaceMenu.class);
            known(test, first);
            blockedShift(test, first, 2);
            menu.clicked(2, 1, ContainerInput.PICKUP, first);
            test.assertTrue(ItemStack.matches(menu.getCarried(), new ItemStack(NewOreItems.LEAD_INGOT))
                    && ItemStack.matches(menu.getCarried(), furnace.getItem(2)), "Right click must split two ingots");
            known(test, first, "lead");
            first.closeContainer();
            var second = actor(test);
            var other = open(test, second, site(test), FurnaceMenu.class);
            known(test, second);
            other.clicked(2, 0, ContainerInput.QUICK_MOVE, second);
            test.assertTrue(furnace.getItem(2).isEmpty() && first.getInventory().countItem(NewOreItems.LEAD_INGOT) == 1
                    && second.getInventory().countItem(NewOreItems.LEAD_INGOT) == 1, "One ingot per collector");
            known(test, second, "lead");
            second.closeContainer();
            test.succeed();
        });
    }

    @GameTest(maxTicks = 480)
    public void hopperHistoryAndWaitingInputDoNotTeach(GameTestHelper test) {
        var level = test.getLevel();
        var below = site(test).below();
        level.setBlockAndUpdate(below, Blocks.HOPPER.defaultBlockState());
        var furnace = start(test, false, NewOreItems.RAW_LEAD, 1);
        var player = actor(test);
        test.runAfterDelay(220, () -> {
            var hopper = open(test, player, below, HopperMenu.class);
            test.assertTrue(furnace.getItem(0).isEmpty() && furnace.getItem(2).isEmpty()
                    && hopper.getSlot(0).getItem().is(NewOreItems.LEAD_INGOT), "Hopper must pull actual lead");
            hopper.clicked(0, 0, ContainerInput.QUICK_MOVE, player);
            test.assertTrue(player.getInventory().countItem(NewOreItems.LEAD_INGOT) == 1, "Missing hopper transfer");
            player.closeContainer();
            known(test, player);
            level.setBlockAndUpdate(below, Blocks.STONE.defaultBlockState());
            furnace.setItem(0, new ItemStack(NewOreItems.RAW_TIN));
        });
        test.runAfterDelay(440, () -> {
            test.assertTrue(furnace.getItem(0).isEmpty() && furnace.getItem(2).is(NewOreItems.TIN_INGOT), "Tin smelt");
            // The vanilla XP ledger now has lead and tin, and the pending input is zinc.
            furnace.setItem(0, new ItemStack(NewOreItems.RAW_ZINC));
            var menu = open(test, player, site(test), FurnaceMenu.class);
            known(test, player);
            menu.clicked(2, 0, ContainerInput.QUICK_MOVE, player);
            test.assertTrue(furnace.getItem(0).is(NewOreItems.RAW_ZINC) && furnace.getItem(2).isEmpty()
                    && player.getInventory().countItem(NewOreItems.TIN_INGOT) == 1, "Wrong tin delivery");
            known(test, player, "tin");
            player.closeContainer();
            test.succeed();
        });
    }

    @GameTest(maxTicks = 160)
    public void sideFluxAndBottomCollectionDoNotIdentifyEitherSample(GameTestHelper test) {
        var level = test.getLevel();
        var pos = site(test);
        var furnace = start(test, true, NewOreItems.RAW_CHROMITE, 1);
        level.setBlockAndUpdate(pos.west(), Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.EAST));
        level.setBlockAndUpdate(pos.below(), Blocks.HOPPER.defaultBlockState());
        var feed = (HopperBlockEntity) level.getBlockEntity(pos.west());
        var drain = (HopperBlockEntity) level.getBlockEntity(pos.below());
        feed.setItem(0, new ItemStack(NewOreItems.FLUORITE, 2));
        var player = actor(test);
        test.runAfterDelay(140, () -> {
            var left = furnace.getItem(FluxSlots.FLUX);
            test.assertTrue(feed.isEmpty() && left.is(NewOreItems.FLUORITE) && (left.getCount() == 1 || left.getCount() == 2),
                    "Side must feed both units and extraction must leave unspent flux");
            test.assertTrue(furnace.getItem(0).isEmpty() && furnace.getItem(2).isEmpty()
                    && furnace.getItem(FluxSlots.BYPRODUCT).isEmpty() && drain.countItem(Items.IRON_NUGGET) == 1
                    && drain.countItem(NewOreItems.CHROMIUM_NUGGET) == 1, "Bottom must drain both actual outputs");
            var hopper = open(test, player, pos.below(), HopperMenu.class);
            hopper.clicked(0, 0, ContainerInput.QUICK_MOVE, player);
            hopper.clicked(1, 0, ContainerInput.QUICK_MOVE, player);
            test.assertTrue(drain.isEmpty() && player.getInventory().countItem(Items.IRON_NUGGET) == 1
                    && player.getInventory().countItem(NewOreItems.CHROMIUM_NUGGET) == 1, "Missing hopper pickups");
            known(test, player);
            player.closeContainer();
            test.succeed();
        });
    }

    @GameTest(maxTicks = 160)
    public void fluxByproductCannotTeachBeforeMainResult(GameTestHelper test) {
        var furnace = start(test, true, NewOreItems.RAW_CHROMITE, 1);
        var player = actor(test);
        var initial = open(test, player, site(test), FluxBlastFurnaceMenu.class);
        put(test, player, 3, NewOreItems.FLUORITE);
        initial.clicked(3, 0, ContainerInput.QUICK_MOVE, player);
        test.assertTrue(!initial.getSlot(3).hasItem() && furnace.getItem(FluxSlots.FLUX).is(NewOreItems.FLUORITE),
                "Shift-click must move the sample into the flux slot");
        known(test, player);
        player.closeContainer();
        test.runAfterDelay(125, () -> {
            var menu = open(test, player, site(test), FluxBlastFurnaceMenu.class);
            test.assertTrue(furnace.getItem(0).isEmpty() && furnace.getItem(2).is(Items.IRON_NUGGET)
                    && furnace.getItem(FluxSlots.BYPRODUCT).is(NewOreItems.CHROMIUM_NUGGET), "Fluxed blast products");
            boolean spent = furnace.getItem(FluxSlots.FLUX).isEmpty();
            blockedShift(test, player, 2);
            menu.clicked(FluxSlots.MENU_BYPRODUCT, 0, ContainerInput.QUICK_MOVE, player);
            test.assertTrue(player.getInventory().countItem(NewOreItems.CHROMIUM_NUGGET) == 1, "Byproduct lost");
            known(test, player);
            menu.clicked(2, 0, ContainerInput.QUICK_MOVE, player);
            test.assertTrue(player.getInventory().countItem(Items.IRON_NUGGET) == 1
                    && player.getInventory().countItem(NewOreItems.CHROMIUM_NUGGET) == 1
                    && furnace.getItem(2).isEmpty() && furnace.getItem(FluxSlots.BYPRODUCT).isEmpty(), "Blast delivery");
            if (spent) known(test, player, "raw_chromite", "fluorite");
            else known(test, player, "raw_chromite");
            player.closeContainer();
            test.succeed();
        });
    }

    @GameTest
    public void onlyTakingTheBlastWindowTeachesSapphire(GameTestHelper test) {
        var level = test.getLevel();
        var pos = site(test);
        level.setBlockAndUpdate(pos, Blocks.CRAFTING_TABLE.defaultBlockState());
        var player = actor(test);
        var other = actor(test);
        var menu = open(test, player, pos, CraftingMenu.class);
        put(test, player, 5, NewOreItems.SAPPHIRE);
        for (int i = 1; i <= 8; i++) if (i != 5) put(test, player, i, Items.GLASS);
        test.assertTrue(!menu.getSlot(0).hasItem(), "Incomplete window");
        put(test, player, 9, Items.GLASS);
        var window = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getValue(
                net.minecraft.resources.Identifier.parse("realistic_worldgen:sapphire_glass"));
        test.assertTrue(window != Blocks.AIR, "Missing Sapphire Glass");
        test.assertTrue(ItemStack.matches(menu.getSlot(0).getItem(), new ItemStack(window, 8)), "Wrong preview");
        known(test, player);
        blockedShift(test, player, 0);
        for (int i = 1; i <= 9; i++) test.assertTrue(menu.getSlot(i).getItem().getCount() == 1, "Lost input");
        menu.clicked(0, 0, ContainerInput.QUICK_MOVE, player);
        test.assertTrue(player.getInventory().countItem(window.asItem()) == 8, "Expected eight windows");
        for (int i = 0; i <= 9; i++) test.assertTrue(!menu.getSlot(i).hasItem(), "Unexpected remainder");
        player.closeContainer();
        known(test, player, "sapphire");
        known(test, other);

        var base = pos.east(2);
        level.setBlockAndUpdate(base, Blocks.STONE.defaultBlockState());
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(base.above()), Direction.UP, base, false);
        for (int i = 0; i < 36; i++) {
            var stack = player.getInventory().getItem(i);
            if (!stack.is(window.asItem())) continue;
            player.getInventory().setItem(i, ItemStack.EMPTY);
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            break;
        }
        player.getMainHandItem().useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
        var state = level.getBlockState(base.above());
        test.assertTrue(state.is(window) && player.getMainHandItem().getCount() == 7, "Survival placement");
        test.assertTrue(window.getExplosionResistance() == Blocks.OBSIDIAN.getExplosionResistance()
                && !state.canOcclude() && state.propagatesSkylightDown(), "Expected a clear blast window");
        var pick = new ItemStack(Items.IRON_PICKAXE);
        test.assertTrue(net.minecraft.world.level.block.Block.getDrops(state, level, base.above(), null, player, pick)
                .isEmpty(), "Glass recovered without Silk Touch");
        pick.enchant(level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
                .getOrThrow(net.minecraft.world.item.enchantment.Enchantments.SILK_TOUCH), 1);
        var drops = net.minecraft.world.level.block.Block.getDrops(state, level, base.above(), null, player, pick);
        test.assertTrue(drops.size() == 1 && ItemStack.matches(drops.getFirst(), new ItemStack(window)), "Silk drop");
        test.succeed();
    }

    @GameTest
    public void saltpeterRequiresTakingThePowderAndOnlyTeachesTheCrafter(GameTestHelper test) {
        var pos = site(test);
        test.getLevel().setBlockAndUpdate(pos, Blocks.CRAFTING_TABLE.defaultBlockState());
        var player = actor(test);
        var other = actor(test);
        var menu = open(test, player, pos, CraftingMenu.class);
        put(test, player, 1, Items.CHARCOAL);
        put(test, player, 5, NewOreItems.SALTPETER);
        test.assertTrue(!menu.getSlot(0).hasItem(), "Missing sulfur");
        put(test, player, 4, Items.SULFUR);
        test.assertTrue(ItemStack.matches(new ItemStack(Items.GUNPOWDER, 2), menu.getSlot(0).getItem()),
                "Missing powder preview");
        known(test, player);
        blockedShift(test, player, 0);
        for (int slot : new int[]{1, 4, 5}) test.assertTrue(menu.getSlot(slot).getItem().getCount() == 1, "Lost input");
        menu.clicked(0, 0, ContainerInput.QUICK_MOVE, player);
        test.assertTrue(player.getInventory().countItem(Items.GUNPOWDER) == 2 && !menu.getSlot(0).hasItem(),
                "Expected one batch of powder");
        for (int i = 1; i <= 9; i++) test.assertTrue(!menu.getSlot(i).hasItem(), "Unspent ingredient");
        known(test, player, "saltpeter");
        known(test, other);
        player.closeContainer();
        test.succeed();
    }

    @GameTest
    public void solarCellLearnsOnlyOnCraft(GameTestHelper test) {
        var pos = site(test);
        test.getLevel().setBlockAndUpdate(pos, Blocks.CRAFTING_TABLE.defaultBlockState());
        var player = actor(test);
        var observer = actor(test);
        var key = net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.RECIPE,
                net.minecraft.resources.Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "gallium_solar_cell"));
        player.getInventory().setItem(2, new ItemStack(Items.DAYLIGHT_DETECTOR));
        player.inventoryMenu.broadcastChanges();
        test.assertTrue(player.getRecipeBook().contains(key), "Detector unlock");
        player.getInventory().clearContent();
        known(test, player);
        var menu = open(test, player, pos, CraftingMenu.class);
        put(test, player, 9, Items.DAYLIGHT_DETECTOR);
        test.assertTrue(!menu.getSlot(0).hasItem(), "Missing the sample");
        put(test, player, 1, NewOreItems.GALLIUM_NUGGET);
        var expected = new ItemStack(WorldgenContent.GALLIUM_SOLAR_CELL);
        test.assertTrue(ItemStack.matches(menu.getSlot(0).getItem(), expected), "Solar cell preview");
        known(test, player);
        blockedShift(test, player, 0);
        menu.clicked(0, 0, ContainerInput.PICKUP, player);
        test.assertTrue(ItemStack.matches(menu.getCarried(), expected), "Take one solar cell");
        for (int i = 1; i <= 9; i++) test.assertTrue(!menu.getSlot(i).hasItem(), "Unspent input " + i);
        known(test, player, "gallium_nugget");
        observer.getInventory().setItem(2, menu.getCarried());
        menu.setCarried(ItemStack.EMPTY);
        observer.inventoryMenu.broadcastChanges();
        known(test, observer);
        player.closeContainer();
        test.succeed();
    }

    @GameTest(maxTicks = 80)
    public void solarCellNotifiesAnObserverOnlyWhenTheReadingChanges(GameTestHelper test) {
        var pos = site(test);
        var level = test.getLevel();
        var cell = WorldgenContent.GALLIUM_SOLAR_CELL;
        var power = net.minecraft.world.level.block.state.properties.BlockStateProperties.POWER;
        var facing = net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING;
        var reader = pos.east();
        // Enclose the cell before adding the observer so setup cannot pulse it.
        for (var side : Direction.values())
            level.setBlockAndUpdate(pos.relative(side), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos, cell.defaultBlockState());
        level.setBlockAndUpdate(reader, Blocks.OBSERVER.defaultBlockState().setValue(facing, Direction.WEST));
        test.runAfterDelay(20, () -> {
            test.assertTrue(level.getBrightness(net.minecraft.world.level.LightLayer.SKY, pos) == 0, "Dark chamber");
            // Seed a stale reading silently, independent of the first staggered tick.
            int flags = net.minecraft.world.level.block.Block.UPDATE_CLIENTS | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE;
            level.setBlock(pos, cell.defaultBlockState().setValue(power, 15), flags);
            var ticks = level.getBlockTicks();
            test.assertTrue(!ticks.hasScheduledTick(reader, Blocks.OBSERVER), "Unexpected setup pulse");
            level.getBlockState(pos).tick(level, pos, level.getRandom());
            test.assertTrue(level.getBlockState(pos).getValue(power) == 0, "Cell did not discharge");
            test.assertTrue(ticks.hasScheduledTick(reader, Blocks.OBSERVER), "Observer missed the power change");
            test.runAfterDelay(8, () -> {
                level.getBlockState(pos).tick(level, pos, level.getRandom());
                test.assertTrue(!ticks.hasScheduledTick(reader, Blocks.OBSERVER), "Pulse for unchanged reading");
                test.succeed();
            });
        });
    }

    @GameTest(maxTicks = 115)
    public void solarCellReadsSkyAndDischargesUnderCover(GameTestHelper test) {
        var pos = site(test);
        var level = test.getLevel();
        var player = actor(test);
        var block = WorldgenContent.GALLIUM_SOLAR_CELL;
        var lit = net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT;
        var power = net.minecraft.world.level.block.state.properties.BlockStateProperties.POWER;
        var sky = net.minecraft.world.level.LightLayer.SKY;
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos.west(2).below(), Blocks.STONE.defaultBlockState());
        player.snapTo(Vec3.atBottomCenterOf(pos.west(2)));
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(block));
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
        float angle = level.environmentAttributes().getValue(net.minecraft.world.attribute.EnvironmentAttributes.SUN_ANGLE, pos);
        double height = Math.max(0, Math.cos(Math.toRadians(angle)));
        int reading = (int)Math.round(level.getBrightness(sky, pos) * height
                * (1 - UraniumGlassContent.sunOcclusion(level, pos)));
        player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
        var placed = level.getBlockState(pos);
        test.assertTrue(player.getMainHandItem().isEmpty() && placed.is(block) && placed.getValue(power) == reading,
                "Wrong placement reading");
        test.assertTrue(placed.getShape(level, pos).max(Direction.Axis.Y) == 6.0 / 16, "Detector height");

        // Simulate a stale noon value under cover without changing the level clock or weather.
        for (var side : Direction.values())
            level.setBlockAndUpdate(pos.relative(side), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos, placed.setValue(power, 0));
        level.setBlockAndUpdate(pos.east(), Blocks.REDSTONE_LAMP.defaultBlockState());
        test.assertTrue(!level.getBlockState(pos.east()).getValue(lit), "Unpowered lamp");
        level.setBlockAndUpdate(pos, placed.setValue(power, 15));
        for (var side : Direction.values())
            test.assertTrue(level.getSignal(pos, side) == 15 && level.getDirectSignal(pos, side) == 0, "Weak output");
        test.assertTrue(level.getBlockState(pos.east()).getValue(lit), "Lamp did not light");
        test.runAfterDelay(96, () -> {
            var state = level.getBlockState(pos);
            test.assertTrue(level.getBrightness(sky, pos) == 0, "Expected a dark chamber");
            test.assertTrue(state.is(block) && state.getValue(power) == 0
                    && !level.getBlockState(pos.east()).getValue(lit), "Stored output survived darkness");
            level.setBlockAndUpdate(pos.west(), Blocks.AIR.defaultBlockState());
            var expected = new ItemStack(block);
            test.assertTrue(ItemStack.matches(expected, state.getCloneItemStack(level, pos, false)), "Wrong pick block");
            var pick = new ItemStack(Items.IRON_PICKAXE);
            test.assertTrue(state.requiresCorrectToolForDrops() && pick.isCorrectToolForDrops(state), "Pickaxe required");
            player.setItemInHand(InteractionHand.MAIN_HAND, pick);
            test.assertTrue(player.gameMode.destroyBlock(pos) && level.getBlockState(pos).isAir(), "Mining failed");
            var drops = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    new net.minecraft.world.phys.AABB(pos).inflate(1));
            test.assertTrue(drops.size() == 1 && ItemStack.matches(drops.getFirst().getItem(), expected), "Single drop");
            known(test, player);
            test.succeed();
        });
    }

    @GameTest
    public void heatSwitchLearnsOnlyOnCraft(GameTestHelper test) {
        var pos = site(test);
        test.getLevel().setBlockAndUpdate(pos, Blocks.CRAFTING_TABLE.defaultBlockState());
        var player = actor(test);
        var observer = actor(test);
        var key = net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.RECIPE,
                net.minecraft.resources.Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "gallium_switch"));
        player.getInventory().setItem(2, new ItemStack(NewOreItems.BRASS_INGOT));
        player.inventoryMenu.broadcastChanges();
        test.assertTrue(player.getRecipeBook().contains(key), "Brass unlock");
        player.getInventory().clearContent();
        known(test, player);
        var menu = open(test, player, pos, CraftingMenu.class);
        put(test, player, 2, Items.GLASS_PANE);
        put(test, player, 4, NewOreItems.BRASS_INGOT);
        put(test, player, 6, NewOreItems.BRASS_INGOT);
        put(test, player, 8, Items.REDSTONE);
        test.assertTrue(!menu.getSlot(0).hasItem(), "Missing the sample");
        put(test, player, 5, NewOreItems.GALLIUM_NUGGET);
        var expected = new ItemStack(WorldgenContent.GALLIUM_SWITCH);
        test.assertTrue(ItemStack.matches(menu.getSlot(0).getItem(), expected), "Switch preview");
        known(test, player);
        blockedShift(test, player, 0);
        menu.clicked(0, 0, ContainerInput.PICKUP, player);
        test.assertTrue(ItemStack.matches(menu.getCarried(), expected), "Take one switch");
        for (int i = 1; i <= 9; i++) test.assertTrue(!menu.getSlot(i).hasItem(), "Unspent input " + i);
        known(test, player, "gallium_nugget");
        observer.getInventory().setItem(2, menu.getCarried());
        menu.setCarried(ItemStack.EMPTY);
        observer.inventoryMenu.broadcastChanges();
        known(test, observer);
        player.closeContainer();
        test.succeed();
    }

    @GameTest(maxTicks = 125)
    public void heatSwitchFollowsCampfireAndDropsOnce(GameTestHelper test) {
        var pos = site(test);
        var level = test.getLevel();
        var player = actor(test);
        // A hot test biome can hold the switch open even in full shade.
        // Isolate the campfire by keeping the ambient air below the reset threshold.
        test.setBiome(net.minecraft.world.level.biome.Biomes.PLAINS);
        test.assertTrue(org.realisticworldgen.fabric.season.SurfaceAir.celsius(level, pos) < 28,
                "A shaded switch must be able to cool here");
        var block = WorldgenContent.GALLIUM_SWITCH;
        var lit = net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT;
        var power = net.minecraft.world.level.block.state.properties.BlockStateProperties.POWER;
        for (int x = -2; x <= 1; x++) for (int z = -1; z <= 1; z++)
            level.setBlockAndUpdate(pos.offset(x, -1, z), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos.above(2), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos.north(), Blocks.REDSTONE_WIRE.defaultBlockState());
        level.setBlockAndUpdate(pos.south(), Blocks.REDSTONE_LAMP.defaultBlockState());
        var fire = Blocks.CAMPFIRE.defaultBlockState();
        level.setBlockAndUpdate(pos.east(), fire.setValue(lit, true));
        player.snapTo(Vec3.atBottomCenterOf(pos.west(2)));
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(block));
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
        player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
        test.assertTrue(player.getMainHandItem().isEmpty() && level.getBlockState(pos).is(block)
                && level.getBlockState(pos).getValue(GalliumSwitchBlock.MELTED), "Hot placement must start off");
        java.util.function.IntConsumer check = expected -> {
            var state = level.getBlockState(pos);
            test.assertTrue(state.is(block) && state.getValue(GalliumSwitchBlock.MELTED) == (expected == 0), "Wrong face");
            for (var side : Direction.values()) {
                test.assertTrue(level.getSignal(pos, side) == expected && level.getDirectSignal(pos, side) == 0,
                        "Wrong switch output " + side);
            }
            test.assertTrue(level.getBlockState(pos.north()).getValue(power) == expected, "Dust did not follow switch");
            test.assertTrue(level.getBlockState(pos.south()).getValue(lit) == (expected > 0), "Lamp did not follow switch");
        };
        test.runAfterDelay(6, () -> {
            check.accept(0);
            level.setBlockAndUpdate(pos.east(), fire.setValue(lit, false));
        });
        test.runAfterDelay(55, () -> {
            check.accept(15);
            level.setBlockAndUpdate(pos.east(), fire.setValue(lit, true));
        });
        test.runAfterDelay(105, () -> {
            check.accept(0);
            var state = level.getBlockState(pos);
            var expected = new ItemStack(block);
            test.assertTrue(ItemStack.matches(expected, state.getCloneItemStack(level, pos, false)), "Wrong pick block");
            var pick = new ItemStack(Items.IRON_PICKAXE);
            test.assertTrue(state.requiresCorrectToolForDrops() && pick.isCorrectToolForDrops(state), "Pickaxe required");
            player.setItemInHand(InteractionHand.MAIN_HAND, pick);
            test.assertTrue(player.gameMode.destroyBlock(pos) && level.getBlockState(pos).isAir(), "Mining failed");
            var drops = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    new net.minecraft.world.phys.AABB(pos).inflate(1));
            test.assertTrue(drops.size() == 1 && ItemStack.matches(drops.getFirst().getItem(), expected), "Single drop");
            known(test, player);
            test.succeed();
        });
    }

    @GameTest
    public void bottleInstrumentsLearnOnlyOnTake(GameTestHelper test) {
        var pos = site(test);
        test.getLevel().setBlockAndUpdate(pos, Blocks.CRAFTING_TABLE.defaultBlockState());
        var observer = actor(test);
        for (boolean dial : new boolean[]{false, true}) {
            var player = actor(test);
            var output = dial ? WorldgenContent.BAROMETER : WorldgenContent.THERMOMETER;
            var name = dial ? "barometer" : "thermometer";
            var recipe = net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.RECIPE,
                    net.minecraft.resources.Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, name + "_from_bottle"));
            player.getInventory().setItem(2, new ItemStack(NewOreItems.BRASS_INGOT));
            player.inventoryMenu.broadcastChanges();
            test.assertTrue(player.getRecipeBook().contains(recipe), "Brass unlocks " + name);
            player.getInventory().clearContent();
            known(test, player);
            var menu = open(test, player, pos, CraftingMenu.class);
            put(test, player, 1, Items.GLASS_PANE);
            put(test, player, 2, Items.GLASS_BOTTLE);
            put(test, player, 3, NewOreItems.TIN_NUGGET);
            put(test, player, 4, NewOreItems.BRASS_INGOT);
            put(test, player, 5, dial ? NewOreItems.BRASS_INGOT : Items.GLASS_PANE);
            if (dial) put(test, player, 6, NewOreItems.BRASS_INGOT);
            put(test, player, 7, NewOreItems.GALLIUM_NUGGET);
            put(test, player, 8, NewOreItems.GALLIUM_NUGGET);
            test.assertTrue(!menu.getSlot(0).hasItem(), "Short a nugget");
            put(test, player, 9, NewOreItems.GALLIUM_NUGGET);
            var expected = new ItemStack(output);
            test.assertTrue(ItemStack.matches(menu.getSlot(0).getItem(), expected), "Preview " + name);
            known(test, player);
            blockedShift(test, player, 0);
            menu.clicked(0, 0, ContainerInput.PICKUP, player);
            test.assertTrue(ItemStack.matches(menu.getCarried(), expected), "Take one " + name);
            for (int i = 1; i <= 9; i++) test.assertTrue(!menu.getSlot(i).hasItem(), "Unspent input " + i);
            known(test, player, "tin", "gallium_nugget");
            observer.getInventory().setItem(2, menu.getCarried());
            menu.setCarried(ItemStack.EMPTY);
            observer.inventoryMenu.broadcastChanges();
            known(test, observer);
            player.closeContainer();
        }
        test.succeed();
    }

    @GameTest
    public void feverThermometerCraftAndShare(GameTestHelper test) {
        var pos = site(test);
        var level = test.getLevel();
        level.setBlockAndUpdate(pos, Blocks.CRAFTING_TABLE.defaultBlockState());
        var miner = actor(test);
        var friend = actor(test);
        var menu = open(test, miner, pos, CraftingMenu.class);
        put(test, miner, 1, Items.GLASS_BOTTLE);
        put(test, miner, 2, NewOreItems.BRASS_INGOT);
        put(test, miner, 3, NewOreItems.TIN_NUGGET);
        for (int slot : new int[]{4, 5}) put(test, miner, slot, NewOreItems.GALLIUM_NUGGET);
        test.assertTrue(!menu.getSlot(0).hasItem(), "Two beads are insufficient");
        put(test, miner, 6, NewOreItems.GALLIUM_NUGGET);
        var tool = RadiationContent.FEVER_THERMOMETER;
        test.assertTrue(ItemStack.matches(menu.getSlot(0).getItem(), new ItemStack(tool)), "Missing instrument");
        known(test, miner);
        blockedShift(test, miner, 0);
        menu.clicked(0, 0, ContainerInput.PICKUP, miner);
        var stack = menu.getCarried();
        test.assertTrue(ItemStack.matches(stack, new ItemStack(tool)), "Take one thermometer");
        for (int i = 1; i <= 9; i++) test.assertTrue(!menu.getSlot(i).hasItem(), "Unspent input");
        menu.setCarried(ItemStack.EMPTY);
        miner.closeContainer();
        known(test, miner, "tin", "gallium_nugget");

        var dose = RadiationDose.TYPE;
        var exposed = (AttachmentTarget) miner;
        exposed.setAttached(dose, Radiation.TIER_1);
        miner.setItemInHand(InteractionHand.MAIN_HAND, stack);
        test.assertTrue(FeverThermometerItem.indicated(miner, stack) == 0, "Unread instrument");
        test.assertTrue(miner.gameMode.useItem(miner, level, stack, InteractionHand.MAIN_HAND).consumesAction()
                && miner.getCooldowns().isOnCooldown(stack), "Main hand reading");
        test.assertTrue(exposed.getAttachedOrElse(dose, 0.0) == Radiation.TIER_1
                && FeverThermometerItem.indicated(miner, stack.copy()) == 3, "Fever indication without dose change");
        var snapshot = stack.copy();
        exposed.setAttached(dose, Radiation.TIER_3);
        test.assertTrue(!tool.use(level, miner, InteractionHand.MAIN_HAND).consumesAction()
                && ItemStack.matches(snapshot, stack) && FeverThermometerItem.indicated(miner, stack) == 3,
                "Cooldown must keep the last reading");
        test.assertTrue(FeverThermometerItem.indicated(miner, new ItemStack(tool)) == 0,
                "Another instrument in the same inventory stays blank");

        miner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        friend.setItemInHand(InteractionHand.OFF_HAND, stack);
        test.assertTrue(FeverThermometerItem.indicated(friend, stack) == 0, "No inherited indication");
        test.assertTrue(friend.gameMode.useItem(friend, level, stack, InteractionHand.OFF_HAND).consumesAction()
                && friend.getCooldowns().isOnCooldown(stack), "Independent offhand reading");
        test.assertTrue(FeverThermometerItem.indicated(friend, friend.getOffhandItem()) == 1
                && FeverThermometerItem.indicated(miner, stack) == 0
                && !((AttachmentTarget) friend).hasAttached(dose), "Only the new reader sees the new reading");
        test.assertTrue(stack.is(tool) && stack.getCount() == 1 && !stack.isDamaged(), "No consumption or wear");
        known(test, friend);
        test.succeed();
    }

    @GameTest
    public void scheeliteBearingRequiresCompletedCraft(GameTestHelper test) {
        var pos = site(test);
        test.getLevel().setBlockAndUpdate(pos, Blocks.CRAFTING_TABLE.defaultBlockState());
        var player = actor(test);
        var menu = open(test, player, pos, CraftingMenu.class);
        for (int slot : new int[]{2, 4, 6, 8}) put(test, player, slot, NewOreItems.BRASS_INGOT);
        put(test, player, 5, FieldMinerals.SCHEELITE);
        var result = WorldgenContent.ANEMOMETER.asItem();
        test.assertTrue(menu.getSlot(0).getItem().is(result), "Missing scheelite anemometer preview");
        known(test, player);
        blockedShift(test, player, 0);
        menu.clicked(0, 0, ContainerInput.QUICK_MOVE, player);
        test.assertTrue(player.getInventory().countItem(result) == 1 && !menu.getSlot(0).hasItem(), "Crafted output");
        for (int i = 1; i <= 9; i++) test.assertTrue(!menu.getSlot(i).hasItem(), "Unspent ingredient");
        known(test, player, "scheelite");
        player.closeContainer();
        test.succeed();
    }

    @GameTest
    public void ilmenitePreviewAndCancellationAreNotSmithing(GameTestHelper test) {
        var pos = site(test);
        test.getLevel().setBlockAndUpdate(pos, Blocks.SMITHING_TABLE.defaultBlockState());
        var player = actor(test);
        for (boolean cancel : new boolean[]{true, false}) {
            var menu = open(test, player, pos, SmithingMenu.class);
            put(test, player, SmithingMenu.TEMPLATE_SLOT, Items.COAST_ARMOR_TRIM_SMITHING_TEMPLATE);
            put(test, player, SmithingMenu.BASE_SLOT, Items.IRON_HELMET);
            put(test, player, SmithingMenu.ADDITIONAL_SLOT, FieldMinerals.ILMENITE);
            var result = menu.getSlot(SmithingMenu.RESULT_SLOT).getItem().copy();
            test.assertTrue(result.is(Items.IRON_HELMET) && result.has(DataComponents.TRIM), "Missing trim");
            known(test, player);
            if (cancel) {
                player.closeContainer();
                test.assertTrue(player.getInventory().countItem(FieldMinerals.ILMENITE) == 1, "Cancelled cost");
                known(test, player);
                player.getInventory().clearContent();
                continue;
            }
            blockedShift(test, player, SmithingMenu.RESULT_SLOT);
            menu.clicked(SmithingMenu.RESULT_SLOT, 0, ContainerInput.PICKUP, player);
            test.assertTrue(ItemStack.matches(result, menu.getCarried()) && !menu.getSlot(SmithingMenu.ADDITIONAL_SLOT).hasItem(),
                    "Smithing must preserve the trim and spend ilmenite");
            known(test, player, "ilmenite");
            player.closeContainer();
        }
        test.succeed();
    }

    @GameTest
    public void removingRubyBeforeFirstEquipmentComparisonClearsCapacity(GameTestHelper test) {
        var player = actor(test);
        player.getFoodData().setFoodLevel(12);
        float start = player.getMaxHealth();
        var pattern = player.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.TRIM_PATTERN)
                .getOrThrow(net.minecraft.world.item.equipment.trim.TrimPatterns.COAST);
        var helmet = net.minecraft.world.item.crafting.SmithingTrimRecipe.applyTrim(
                new ItemStack(Items.IRON_HELMET), new ItemStack(NewOreItems.RUBY), pattern);
        player.setItemSlot(EquipmentSlot.HEAD, helmet);
        // Simulate the load callback before vanilla has collected any worn slots.
        TrimBonuses.refresh(player, player.getHealth());
        test.assertTrue(player.getMaxHealth() == start + 0.5F, "Expected loaded ruby capacity");
        player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
        player.getInventory().setItem(10, helmet);
        player.doTick();
        test.assertTrue(player.getMaxHealth() == start && player.getInventory().getItem(10) == helmet,
                "Moving the helmet into storage before the first tick left stale capacity");
        known(test, player);
        test.succeed();
    }

    @GameTest
    public void rubyTrimAddsCapacityWithoutHealingOrTeachingTheWearer(GameTestHelper test) {
        var pos = site(test);
        test.getLevel().setBlockAndUpdate(pos, Blocks.SMITHING_TABLE.defaultBlockState());
        var smith = actor(test);
        var wearer = actor(test);
        var menu = open(test, smith, pos, SmithingMenu.class);
        put(test, smith, SmithingMenu.TEMPLATE_SLOT, Items.COAST_ARMOR_TRIM_SMITHING_TEMPLATE);
        put(test, smith, SmithingMenu.BASE_SLOT, Items.IRON_HELMET);
        put(test, smith, SmithingMenu.ADDITIONAL_SLOT, NewOreItems.RUBY);
        var preview = menu.getSlot(SmithingMenu.RESULT_SLOT).getItem().copy();
        test.assertTrue(preview.has(DataComponents.TRIM), "Missing ruby trim preview");
        known(test, smith);
        menu.clicked(SmithingMenu.RESULT_SLOT, 0, ContainerInput.PICKUP, smith);
        var helmet = menu.getCarried();
        test.assertTrue(ItemStack.matches(preview, helmet) && !menu.getSlot(SmithingMenu.BASE_SLOT).hasItem()
                && !menu.getSlot(SmithingMenu.TEMPLATE_SLOT).hasItem() && !menu.getSlot(SmithingMenu.ADDITIONAL_SLOT).hasItem(),
                "Spend the helmet, template and ruby once");
        known(test, smith, "ruby");
        menu.setCarried(ItemStack.EMPTY);
        smith.closeContainer();

        float start = wearer.getMaxHealth();
        wearer.getFoodData().setFoodLevel(12);
        wearer.setHealth(start - 2);
        wearer.setItemSlot(EquipmentSlot.HEAD, helmet);
        wearer.doTick();
        test.assertTrue(wearer.getMaxHealth() == start + 0.5F && wearer.getHealth() == start - 2,
                "Wearing ruby should give capacity only");
        wearer.heal(3);
        test.assertTrue(wearer.getHealth() == start + 0.5F, "Healing can fill the bonus");
        wearer.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
        wearer.doTick();
        test.assertTrue(wearer.getMaxHealth() == start && wearer.getHealth() == start, "Remove excess health");
        known(test, wearer);
        test.succeed();
    }


    @GameTest
    public void chromiumCutsWearOnWornArmorOnly(GameTestHelper test) {
        var pos = site(test);
        test.getLevel().setBlockAndUpdate(pos, Blocks.SMITHING_TABLE.defaultBlockState());
        var player = actor(test);
        // A fresh test connection has the same loading protection as a joining player.
        player.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
        test.assertTrue(player.connection.hasClientLoaded() && !player.hasInfiniteMaterials()
                && !player.getAbilities().invulnerable, "Expected a damageable Survival player");
        var menu = open(test, player, pos, SmithingMenu.class);
        put(test, player, SmithingMenu.TEMPLATE_SLOT, Items.COAST_ARMOR_TRIM_SMITHING_TEMPLATE);
        put(test, player, SmithingMenu.BASE_SLOT, Items.IRON_HELMET);
        put(test, player, SmithingMenu.ADDITIONAL_SLOT, NewOreItems.CHROMIUM_INGOT);
        menu.clicked(SmithingMenu.RESULT_SLOT, 0, ContainerInput.PICKUP, player);
        var helmet = menu.getCarried();
        test.assertTrue(helmet.is(Items.IRON_HELMET) && helmet.has(DataComponents.TRIM), "Missing chromium trim");
        menu.setCarried(ItemStack.EMPTY);
        player.closeContainer();
        known(test, player);

        // 80 points charge exactly 20 durability before trims. No random rounding in these cases.
        player.getAttribute(Attributes.MAX_HEALTH).setBaseValue(120);
        var armor = java.util.List.of(Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS);
        player.setItemSlot(EquipmentSlot.MAINHAND, helmet);
        for (int count : new int[]{0, 1, 4, 0}) {
            int i = 0;
            for (var item : armor) {
                var piece = new ItemStack(item);
                if (i++ < count) piece.set(DataComponents.TRIM, helmet.get(DataComponents.TRIM));
                player.setItemSlot(piece.get(DataComponents.EQUIPPABLE).slot(), piece);
            }
            player.setHealth(120);
            player.setInvulnerableTime(0);
            player.damageCooldownTime = 0;
            test.assertTrue(player.hurtServer(test.getLevel(), player.damageSources().cactus(), 80F), "Hit rejected");
            for (var slot : java.util.List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
                test.assertTrue(player.getItemBySlot(slot).getDamageValue() == 20 - count,
                        "Wrong wear on " + slot + " with " + count + " chromium trims");
            }
        }
        test.assertTrue(helmet.getDamageValue() == 0, "Held helmet took wear");
        known(test, player);
        test.succeed();
    }

    @GameTest
    public void sapphireOnlyHelpsWhileWorn(GameTestHelper test) {
        var pos = site(test);
        test.getLevel().setBlockAndUpdate(pos, Blocks.SMITHING_TABLE.defaultBlockState());
        var player = actor(test);
        var water = player.getAttribute(Attributes.WATER_MOVEMENT_EFFICIENCY);
        double start = water.getValue();
        var menu = open(test, player, pos, SmithingMenu.class);
        put(test, player, SmithingMenu.TEMPLATE_SLOT, Items.COAST_ARMOR_TRIM_SMITHING_TEMPLATE);
        put(test, player, SmithingMenu.BASE_SLOT, Items.IRON_HELMET);
        put(test, player, SmithingMenu.ADDITIONAL_SLOT, NewOreItems.SAPPHIRE);
        var preview = menu.getSlot(SmithingMenu.RESULT_SLOT).getItem().copy();
        test.assertTrue(preview.has(DataComponents.TRIM) && water.getValue() == start, "Preview grants no bonus");
        known(test, player);
        menu.clicked(SmithingMenu.RESULT_SLOT, 0, ContainerInput.PICKUP, player);
        test.assertTrue(ItemStack.matches(preview, menu.getCarried()) && !menu.getSlot(SmithingMenu.BASE_SLOT).hasItem()
                && !menu.getSlot(SmithingMenu.TEMPLATE_SLOT).hasItem() && !menu.getSlot(SmithingMenu.ADDITIONAL_SLOT).hasItem(),
                "Smithing must consume all three inputs");
        known(test, player, "sapphire");
        var helmet = menu.getCarried();
        menu.setCarried(ItemStack.EMPTY);
        player.closeContainer();

        player.setItemSlot(EquipmentSlot.MAINHAND, helmet);
        player.doTick();
        test.assertTrue(water.getValue() == start, "Carrying a helmet grants no bonus");
        player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        player.setItemSlot(EquipmentSlot.HEAD, helmet);
        player.doTick();
        test.assertTrue(Math.abs(water.getValue() - start - 0.05) < 1e-9, "Missing worn sapphire bonus");
        player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
        player.doTick();
        test.assertTrue(water.getValue() == start, "Unequipping left a bonus behind");
        known(test, player, "sapphire");
        test.succeed();
    }

    @GameTest
    public void opalTrimChangesFishingLuckOnlyWhenWorn(GameTestHelper test) {
        var pos = site(test);
        test.getLevel().setBlockAndUpdate(pos, Blocks.SMITHING_TABLE.defaultBlockState());
        var player = actor(test);
        float start = player.getLuck();
        var menu = open(test, player, pos, SmithingMenu.class);
        put(test, player, SmithingMenu.TEMPLATE_SLOT, Items.COAST_ARMOR_TRIM_SMITHING_TEMPLATE);
        put(test, player, SmithingMenu.BASE_SLOT, Items.IRON_BOOTS);
        put(test, player, SmithingMenu.ADDITIONAL_SLOT, NewOreItems.OPAL);
        var preview = menu.getSlot(SmithingMenu.RESULT_SLOT).getItem().copy();
        test.assertTrue(preview.has(DataComponents.TRIM) && player.getLuck() == start, "Preview changed Luck");
        known(test, player);
        menu.clicked(SmithingMenu.RESULT_SLOT, 0, ContainerInput.PICKUP, player);
        var boots = menu.getCarried();
        test.assertTrue(ItemStack.matches(preview, boots) && !menu.getSlot(SmithingMenu.BASE_SLOT).hasItem()
                && !menu.getSlot(SmithingMenu.TEMPLATE_SLOT).hasItem() && !menu.getSlot(SmithingMenu.ADDITIONAL_SLOT).hasItem(),
                "Smithing must spend the template, boots and loose opal");
        known(test, player, "opal");
        menu.setCarried(ItemStack.EMPTY);
        player.closeContainer();
        player.setItemSlot(EquipmentSlot.FEET, boots);
        player.doTick();
        test.assertTrue(player.getLuck() == start + 0.25F, "Worn boots must raise player Luck");
        player.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
        player.setItemSlot(EquipmentSlot.MAINHAND, boots);
        player.doTick();
        test.assertTrue(player.getLuck() == start, "Held boots must lose the bonus");
        test.succeed();
    }

    @GameTest
    public void jadeTrimOnlyShortensNewPoison(GameTestHelper test) {
        var pos = site(test);
        test.getLevel().setBlockAndUpdate(pos, Blocks.SMITHING_TABLE.defaultBlockState());
        var player = actor(test);
        var menu = open(test, player, pos, SmithingMenu.class);
        put(test, player, SmithingMenu.TEMPLATE_SLOT, Items.COAST_ARMOR_TRIM_SMITHING_TEMPLATE);
        put(test, player, SmithingMenu.BASE_SLOT, Items.IRON_HELMET);
        put(test, player, SmithingMenu.ADDITIONAL_SLOT, NewOreItems.JADE);
        test.assertTrue(menu.getSlot(SmithingMenu.RESULT_SLOT).getItem().has(DataComponents.TRIM), "No jade trim");
        known(test, player);
        menu.clicked(SmithingMenu.RESULT_SLOT, 0, ContainerInput.PICKUP, player);
        known(test, player, "jade");
        var helmet = menu.getCarried();
        menu.setCarried(ItemStack.EMPTY);
        player.closeContainer();
        player.setItemSlot(EquipmentSlot.HEAD, helmet);
        var dose = MercuryFluid.poisonEffect();
        player.addEffect(dose);
        player.addEffect(dose, player);
        var active = player.getEffect(MobEffects.POISON);
        test.assertTrue(active != null && active.getDuration() == 540 && active.getAmplifier() == 1
                && dose.getDuration() == 600, "Expected one reduction on each dose of Poison II");
        player.addEffect(new MobEffectInstance(MobEffects.HUNGER, 60));
        test.assertTrue(player.getEffect(MobEffects.HUNGER).getDuration() == 60, "Hunger changed");
        player.removeEffect(MobEffects.POISON);
        var layered = new MobEffectInstance(MobEffects.POISON, 80, 1, false, true, true,
                new MobEffectInstance(MobEffects.POISON, 120));
        player.addEffect(layered);
        test.assertTrue(player.getEffect(MobEffects.POISON) == layered, "Pre-layered poison must remain intact");
        player.removeEffect(MobEffects.POISON);
        player.addEffect(dose);
        player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
        test.assertTrue(player.getEffect(MobEffects.POISON).getDuration() == 540, "Existing poison changed");
        player.addEffect(dose);
        test.assertTrue(player.getEffect(MobEffects.POISON).getDuration() == 600, "Unequipped protection lingered");
        player.removeEffect(MobEffects.POISON);
        player.removeEffect(MobEffects.HUNGER);
        test.succeed();
    }

    private static BrewingStandBlockEntity prepared(GameTestHelper test) {
        var pos = site(test);
        var level = test.getLevel();
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos, Blocks.BREWING_STAND.defaultBlockState());
        var stand = (BrewingStandBlockEntity) level.getBlockEntity(pos);
        stand.setItem(0, PotionContents.createItemStack(Items.POTION, Potions.AWKWARD));
        stand.setItem(4, new ItemStack(Items.BLAZE_POWDER));
        return stand;
    }

    @GameTest(maxTicks = 460)
    public void rubyDrinkOnCursorClosesBeforeDeathLoot(GameTestHelper test) {
        takeBrewAtClose(test, true);
    }

    @GameTest(maxTicks = 460)
    public void fluoriteSplashOnCursorClosesBeforeDisconnect(GameTestHelper test) {
        takeBrewAtClose(test, false);
    }

    private static void takeBrewAtClose(GameTestHelper test, boolean death) {
        var stand = prepared(test);
        var level = test.getLevel();
        var kind = death ? Items.POTION : Items.SPLASH_POTION;
        stand.setItem(0, PotionContents.createItemStack(kind, Potions.AWKWARD));
        stand.setItem(1, PotionContents.createItemStack(Items.LINGERING_POTION, Potions.AWKWARD));
        var supplier = actor(test);
        open(test, supplier, site(test), BrewingStandMenu.class);
        put(test, supplier, 3, death ? NewOreItems.RUBY : NewOreItems.FLUORITE);
        var collector = actor(test);
        var menu = open(test, collector, site(test), BrewingStandMenu.class);
        test.runAfterDelay(420, () -> {
            var brew = net.minecraft.core.registries.BuiltInRegistries.POTION.getOrThrow(
                    death ? OpalExperiment.HEALTH_BOOST : OpalExperiment.GLOWING);
            var taken = PotionContents.createItemStack(kind, brew);
            var left = PotionContents.createItemStack(Items.LINGERING_POTION, brew);
            known(test, supplier, death ? "ruby" : "fluorite");
            test.assertTrue(!FieldTransfers.active(menu), "Bottles in the stand alone must not opt in");
            menu.clicked(0, 0, ContainerInput.PICKUP, collector);
            known(test, collector);
            test.assertTrue(stand.getItem(0).isEmpty() && ItemStack.matches(menu.getCarried(), taken),
                    "Take one finished bottle on the cursor");
            boolean drop = death && !level.getGameRules().get(net.minecraft.world.level.gamerules.GameRules.KEEP_INVENTORY);
            if (death) {
                collector.setHealth(0);
                collector.die(collector.damageSources().generic());
            } else {
                collector.disconnect();
            }
            test.assertTrue(collector.containerMenu == collector.inventoryMenu && menu.getCarried().isEmpty()
                    && stand.getItem(0).isEmpty() && ItemStack.matches(stand.getItem(1), left),
                    "Return only the cursor before death loot or the player save");
            if (death) level.setBlockAndUpdate(site(test), Blocks.AIR.defaultBlockState());
            menu.removed(collector);
            long saved = collector.getInventory().getNonEquipmentItems().stream()
                    .filter(stack -> ItemStack.matches(stack, taken)).count();
            var drops = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    collector.getBoundingBox().inflate(3), e -> ItemStack.matches(e.getItem(), taken));
            test.assertTrue(saved == (drop ? 0 : 1) && drops.size() == (drop ? 1 : 0),
                    "One intact brew across loot and inventory after repeated cleanup");
            test.succeed();
        });
    }

    @GameTest(maxTicks = 460)
    public void jadeBrewerLearnsAndDrinkerResistsFreshPoison(GameTestHelper test) {
        var level = test.getLevel();
        var stand = prepared(test);
        var supplier = actor(test);
        var drinker = actor(test);
        stand.setItem(1, PotionContents.createItemStack(Items.SPLASH_POTION, Potions.AWKWARD));
        stand.setItem(2, PotionContents.createItemStack(Items.LINGERING_POTION, Potions.AWKWARD));
        open(test, supplier, site(test), BrewingStandMenu.class);
        put(test, supplier, 3, NewOreItems.JADE);
        supplier.closeContainer();
        var menu = (BrewingStandMenu) open(test, drinker, site(test), BrewingStandMenu.class);
        test.runAfterDelay(30, () -> {
            test.assertTrue(menu.getBrewingTicks() > 0 && SampleKnowledge.unknown(drinker, stand.getItem(3)),
                    "Stand must hide the unfinished experiment");
            known(test, supplier);
            known(test, drinker);
        });
        test.runAfterDelay(420, () -> {
            var brew = net.minecraft.core.registries.BuiltInRegistries.POTION.getOrThrow(OpalExperiment.ANTIDOTE);
            var bottles = new Item[]{Items.POTION, Items.SPLASH_POTION, Items.LINGERING_POTION};
            for (int i = 0; i < bottles.length; i++)
                test.assertTrue(ItemStack.matches(stand.getItem(i), PotionContents.createItemStack(bottles[i], brew)),
                        "Unexpected Antidote result in slot " + i);
            test.assertTrue(stand.getItem(3).isEmpty() && stand.getItem(4).isEmpty(), "Spend the jade and fuel");
            known(test, supplier, "jade");
            known(test, drinker);
            test.assertTrue(!FieldTransfers.active(menu), "Stand inventory is not carried");
            menu.clicked(0, 0, ContainerInput.PICKUP, drinker);
            test.assertTrue(FieldTransfers.active(menu), "Protect the cursor bottle");
            menu.clicked(32, 0, ContainerInput.PICKUP, drinker);
            drinker.closeContainer();
            var hand = drinker.getMainHandItem();
            test.assertTrue(hand.is(Items.POTION), "Collect the drink");
            var empty = hand.finishUsingItem(level, drinker);
            drinker.setItemInHand(InteractionHand.MAIN_HAND, empty);
            var guard = drinker.getEffect(OpalExperiment.antidote());
            test.assertTrue(empty.is(Items.GLASS_BOTTLE) && guard != null && guard.getDuration() == 4800,
                    "Expected four minutes and an empty bottle");
            test.assertTrue(!drinker.addEffect(MercuryFluid.poisonEffect())
                    && !drinker.addEffect(new MobEffectInstance(MobEffects.POISON, 60), supplier)
                    && !drinker.hasEffect(MobEffects.POISON), "Fresh Poison reached the drinker");
            test.assertTrue(supplier.addEffect(MercuryFluid.poisonEffect()), "Protection leaked to the brewer");
            test.assertTrue(drinker.addEffect(new MobEffectInstance(MobEffects.HUNGER, 60))
                    && drinker.addEffect(new MobEffectInstance(MobEffects.NAUSEA, 60)), "Other hazards changed");
            drinker.removeEffect(OpalExperiment.antidote());
            test.assertTrue(drinker.addEffect(MercuryFluid.poisonEffect()), "Permanent protection");
            known(test, drinker);
            test.succeed();
        });
    }

    @GameTest(maxTicks = 460)
    public void hopperAntidoteHasNoWitnessAndLeavesOldPoisonAlone(GameTestHelper test) {
        var level = test.getLevel();
        var pos = site(test);
        var stand = prepared(test);
        stand.setItem(1, PotionContents.createItemStack(Items.POTION, Potions.WATER));
        level.setBlockAndUpdate(pos.above(), Blocks.HOPPER.defaultBlockState());
        var hopper = (HopperBlockEntity) level.getBlockEntity(pos.above());
        hopper.setItem(0, new ItemStack(NewOreItems.JADE));
        var watcher = actor(test);
        var menu = open(test, watcher, pos, BrewingStandMenu.class);
        watcher.snapTo(Vec3.atBottomCenterOf(pos.east(2).above()));
        test.runAfterDelay(420, () -> {
            var brew = net.minecraft.core.registries.BuiltInRegistries.POTION.getOrThrow(OpalExperiment.ANTIDOTE);
            test.assertTrue(hopper.isEmpty() && stand.getItem(3).isEmpty()
                    && ItemStack.matches(stand.getItem(0), PotionContents.createItemStack(Items.POTION, brew))
                    && ItemStack.matches(stand.getItem(1), PotionContents.createItemStack(Items.POTION, Potions.WATER)),
                    "Automated stand must only convert the Awkward Potion");
            menu.clicked(0, 0, ContainerInput.SWAP, watcher);
            watcher.closeContainer();
            watcher.addEffect(new MobEffectInstance(MobEffects.POISON, 60));
            var empty = watcher.getMainHandItem().finishUsingItem(level, watcher);
            watcher.setItemInHand(InteractionHand.MAIN_HAND, empty);
            test.assertTrue(watcher.hasEffect(OpalExperiment.antidote()), "Hopper bottle has no effect");
            watcher.forceAddEffect(MercuryFluid.poisonEffect(), null);
            var old = watcher.getEffect(MobEffects.POISON);
            test.assertTrue(old != null && old.getDuration() == 60 && old.getAmplifier() == 0,
                    "Antidote cleared old Poison or allowed the stronger refresh");
            known(test, watcher);
            test.succeed();
        });
    }

    @GameTest(maxTicks = 460)
    public void minedRubyTeachesOnlyItsBrewerAndSuppliesDrinksAndArrows(GameTestHelper test) {
        var stand = prepared(test);
        var level = test.getLevel();
        var supplier = actor(test);
        var collector = actor(test);
        var bottles = new Item[]{Items.POTION, Items.SPLASH_POTION, Items.LINGERING_POTION};
        for (int i = 1; i < bottles.length; i++)
            stand.setItem(i, PotionContents.createItemStack(bottles[i], Potions.AWKWARD));

        var ore = site(test).east();
        level.setBlockAndUpdate(ore, HostOreContent.modBlock("realistic_worldgen:marble_ruby_ore").defaultBlockState());
        supplier.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_PICKAXE));
        test.assertTrue(supplier.gameMode.destroyBlock(ore), "Survival mining rejected");
        var drops = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(ore).inflate(0.5));
        test.assertTrue(drops.size() == 1 && ItemStack.matches(drops.getFirst().getItem(), new ItemStack(NewOreItems.RUBY)),
                "Expected one loose ruby without Fortune");
        var drop = drops.getFirst();
        drop.setNoPickUpDelay();
        drop.playerTouch(supplier);
        var brew = open(test, supplier, site(test), BrewingStandMenu.class);
        var source = brew.slots.stream().filter(s -> s.container == supplier.getInventory() && s.getItem().is(NewOreItems.RUBY))
                .findFirst().orElseThrow();
        test.assertTrue(SampleKnowledge.unknown(supplier, source.getItem()), "Pickup must keep the sample hidden");
        brew.clicked(source.index, 0, ContainerInput.PICKUP, supplier);
        brew.clicked(3, 0, ContainerInput.PICKUP, supplier);
        test.assertTrue(stand.getItem(3).is(NewOreItems.RUBY) && brew.getCarried().isEmpty(), "Missing ruby");
        supplier.closeContainer();
        var menu = (BrewingStandMenu) open(test, collector, site(test), BrewingStandMenu.class);
        test.runAfterDelay(30, () -> {
            test.assertTrue(menu.getBrewingTicks() > 0 && SampleKnowledge.unknown(collector, stand.getItem(3)),
                    "Observer must see an unidentified sample during brewing");
            known(test, supplier);
            known(test, collector);
        });
        test.runAfterDelay(420, () -> {
            var boost = net.minecraft.core.registries.BuiltInRegistries.POTION.getOrThrow(OpalExperiment.HEALTH_BOOST);
            test.assertTrue(stand.getItem(3).isEmpty() && stand.getItem(4).isEmpty(), "Expected one gem and fuel spent");
            for (int i = 0; i < bottles.length; i++)
                test.assertTrue(ItemStack.matches(stand.getItem(i), PotionContents.createItemStack(bottles[i], boost)),
                        "Incorrect Health Boost bottle " + i);
            known(test, supplier, "ruby");
            known(test, collector);
            menu.clicked(0, 0, ContainerInput.SWAP, collector);
            menu.clicked(2, 1, ContainerInput.SWAP, collector);
            collector.closeContainer();
            var hand = collector.getMainHandItem();
            test.assertTrue(hand.is(Items.POTION), "Collect brewed drink");
            float max = collector.getMaxHealth(), health = collector.getHealth();
            var empty = hand.finishUsingItem(level, collector);
            collector.setItemInHand(InteractionHand.MAIN_HAND, empty);
            var effect = collector.getEffect(net.minecraft.world.effect.MobEffects.HEALTH_BOOST);
            test.assertTrue(empty.is(Items.GLASS_BOTTLE) && effect != null && effect.getAmplifier() == 0
                    && effect.getDuration() == 3600 && collector.getMaxHealth() == max + 4 && collector.getHealth() == health,
                    "Drink raises capacity by two hearts for three minutes without healing");
            collector.removeEffect(net.minecraft.world.effect.MobEffects.HEALTH_BOOST);
            test.assertTrue(collector.getMaxHealth() == max, "No permanent boost");

            var table = site(test).north();
            level.setBlockAndUpdate(table, Blocks.CRAFTING_TABLE.defaultBlockState());
            var craft = open(test, collector, table, CraftingMenu.class);
            craft.clicked(5, 1, ContainerInput.SWAP, collector);
            for (int i = 1; i <= 8; i++) if (i != 5) put(test, collector, i, Items.ARROW);
            test.assertTrue(!craft.getSlot(0).hasItem(), "Seven arrows must not suffice");
            put(test, collector, 9, Items.ARROW);
            craft.clicked(0, 0, ContainerInput.PICKUP, collector);
            var tipped = PotionContents.createItemStack(Items.TIPPED_ARROW, boost);
            tipped.setCount(8);
            test.assertTrue(ItemStack.matches(tipped, craft.getCarried()), "One lingering bottle must tip eight arrows");
            for (int i = 1; i <= 9; i++) test.assertTrue(!craft.getSlot(i).hasItem(), "Unspent arrow input");
            known(test, collector);
            collector.closeContainer();
            test.succeed();
        });
    }

    @GameTest(maxTicks = 460)
    public void hopperRubyAndBottleConversionsGiveNoDiscovery(GameTestHelper test) {
        var level = test.getLevel();
        var pos = site(test);
        var stand = prepared(test);
        var boost = net.minecraft.core.registries.BuiltInRegistries.POTION.getOrThrow(OpalExperiment.HEALTH_BOOST);
        stand.setItem(1, PotionContents.createItemStack(Items.POTION, Potions.WATER));
        stand.setItem(2, PotionContents.createItemStack(Items.POTION, boost));
        level.setBlockAndUpdate(pos.above(), Blocks.HOPPER.defaultBlockState());
        var hopper = (net.minecraft.world.level.block.entity.HopperBlockEntity) level.getBlockEntity(pos.above());
        hopper.setItem(0, new ItemStack(NewOreItems.RUBY));

        var player = actor(test);
        var inputs = new Item[]{Items.POTION, Items.SPLASH_POTION};
        var reagents = new Item[]{Items.GUNPOWDER, Items.DRAGON_BREATH};
        var outputs = new Item[]{Items.SPLASH_POTION, Items.LINGERING_POTION};
        var stations = new BrewingStandBlockEntity[2];
        for (int i = 0; i < 2; i++) {
            var p = i == 0 ? pos.west(2) : pos.east(2);
            level.setBlockAndUpdate(p.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(p, Blocks.BREWING_STAND.defaultBlockState());
            stations[i] = (BrewingStandBlockEntity) level.getBlockEntity(p);
            stations[i].setItem(0, PotionContents.createItemStack(inputs[i], boost));
            stations[i].setItem(4, new ItemStack(Items.BLAZE_POWDER));
            open(test, player, p, BrewingStandMenu.class);
            put(test, player, 3, reagents[i]);
            player.closeContainer();
        }
        player.snapTo(Vec3.atBottomCenterOf(pos.east(2).above()));
        test.runAfterDelay(420, () -> {
            test.assertTrue(hopper.isEmpty() && stand.getItem(3).isEmpty()
                    && ItemStack.matches(stand.getItem(0), PotionContents.createItemStack(Items.POTION, boost))
                    && ItemStack.matches(stand.getItem(1), PotionContents.createItemStack(Items.POTION, Potions.WATER))
                    && ItemStack.matches(stand.getItem(2), PotionContents.createItemStack(Items.POTION, boost)),
                    "Only the Awkward Potion may change");
            for (int i = 0; i < stations.length; i++)
                test.assertTrue(ItemStack.matches(stations[i].getItem(0), PotionContents.createItemStack(outputs[i], boost)),
                        "Wrong conversion " + i);
            test.assertTrue(stations[0].getItem(3).isEmpty() && stations[1].getItem(3).is(Items.GLASS_BOTTLE),
                    "Spend powder and return the dragon breath bottle");
            known(test, player);
            test.succeed();
        });
    }

    @GameTest(maxTicks = 460)
    public void oneFluoriteMarksOnlyItsBrewerAfterAllThreeBottlesChange(GameTestHelper test) {
        var stand = prepared(test);
        var bottles = new Item[]{Items.POTION, Items.SPLASH_POTION, Items.LINGERING_POTION};
        for (int slot = 1; slot < bottles.length; slot++)
            stand.setItem(slot, PotionContents.createItemStack(bottles[slot], Potions.AWKWARD));
        var supplier = actor(test);
        open(test, supplier, site(test), BrewingStandMenu.class);
        put(test, supplier, 3, NewOreItems.FLUORITE);
        known(test, supplier);
        supplier.closeContainer();
        var collector = actor(test);
        var menu = open(test, collector, site(test), BrewingStandMenu.class);
        test.runAfterDelay(30, () -> {
            test.assertTrue(((BrewingStandMenu) menu).getBrewingTicks() > 0, "Expected an active brew");
            known(test, supplier);
            known(test, collector);
        });
        test.runAfterDelay(420, () -> {
            var glow = net.minecraft.core.registries.BuiltInRegistries.POTION.getOrThrow(OpalExperiment.GLOWING);
            test.assertTrue(stand.getItem(3).isEmpty(), "Expected one spent fluorite");
            for (int slot = 0; slot < bottles.length; slot++)
                test.assertTrue(ItemStack.matches(stand.getItem(slot), PotionContents.createItemStack(bottles[slot], glow)),
                        "Wrong Glowing bottle in slot " + slot);
            known(test, supplier, "fluorite");
            menu.clicked(1, 0, ContainerInput.QUICK_MOVE, collector);
            test.assertTrue(stand.getItem(1).isEmpty() && collector.getInventory().countItem(Items.SPLASH_POTION) == 1,
                    "Visitor did not collect the splash potion");
            known(test, collector);
            collector.closeContainer();
            test.succeed();
        });
    }

    @GameTest(maxTicks = 460)
    public void opalCreditBelongsToSupplierEvenAfterClosing(GameTestHelper test) {
        var stand = prepared(test);
        var supplier = actor(test);
        open(test, supplier, site(test), BrewingStandMenu.class);
        put(test, supplier, 3, NewOreItems.OPAL);
        supplier.closeContainer();
        known(test, supplier);
        var collector = actor(test);
        var menu = open(test, collector, site(test), BrewingStandMenu.class);
        test.runAfterDelay(30, () -> {
            test.assertTrue(((BrewingStandMenu)menu).getBrewingTicks() > 0, "Expected a running brew");
            known(test, supplier);
            known(test, collector);
        });
        test.runAfterDelay(420, () -> {
            test.assertTrue(stand.getItem(3).isEmpty() && ItemStack.matches(stand.getItem(0),
                    PotionContents.createItemStack(Items.POTION, Potions.LUCK)), "Expected a spent gem and Luck");
            known(test, supplier, "opal");
            known(test, collector);
            menu.clicked(0, 0, ContainerInput.QUICK_MOVE, collector);
            test.assertTrue(stand.getItem(0).isEmpty() && collector.getInventory().countItem(Items.POTION) == 1,
                    "Other player collected the result");
            known(test, collector);
            collector.closeContainer();
            test.succeed();
        });
    }

    @GameTest(maxTicks = 460)
    public void rejectedStandClicksKeepOpalDiscovery(GameTestHelper test) {
        rejectedStandClicks(test, NewOreItems.OPAL, "opal", PotionContents.createItemStack(Items.POTION, Potions.LUCK));
    }

    @GameTest(maxTicks = 460)
    public void rejectedStandClicksKeepJadeDiscovery(GameTestHelper test) {
        rejectedStandClicks(test, NewOreItems.JADE, "jade", antidoteBottle());
    }

    private static ItemStack antidoteBottle() {
        var potion = net.minecraft.core.registries.BuiltInRegistries.POTION.getOrThrow(OpalExperiment.ANTIDOTE);
        return PotionContents.createItemStack(Items.POTION, potion);
    }

    private static void rejectedStandClicks(GameTestHelper test, Item reagent, String sample, ItemStack result) {
        var stand = prepared(test);
        var brewer = actor(test);
        open(test, brewer, site(test), BrewingStandMenu.class);
        put(test, brewer, 3, reagent);
        brewer.closeContainer();
        var visitor = actor(test);
        var menu = (BrewingStandMenu) open(test, visitor, site(test), BrewingStandMenu.class);
        test.runAfterDelay(30, () -> {
            test.assertTrue(menu.getBrewingTicks() > 0 && menu.getTotalFuel() > 0
                    && menu.getFuel() == menu.getTotalFuel() - 1 && stand.getItem(4).isEmpty(),
                    "The stand must consume the powder and start one batch");
            // Stone brews Infestation. Check this filler against the active recipes first.
            var filler = new ItemStack(Items.COBBLESTONE);
            test.assertTrue(menu.getSlot(3).mayPlace(new ItemStack(Items.STONE))
                    && !menu.getSlot(3).mayPlace(filler) && !menu.getSlot(0).mayPlace(filler),
                    "Expected stone to be a reagent and cobblestone to be rejected");
            var gem = stand.getItem(3);
            var bottle = stand.getItem(0);
            for (int i = 0; i < 36; i++) visitor.getInventory().setItem(i, new ItemStack(Items.COBBLESTONE, 64));
            menu.clicked(3, 0, ContainerInput.QUICK_MOVE, visitor);
            menu.clicked(3, 0, ContainerInput.SWAP, visitor);
            menu.clicked(1, 0, ContainerInput.PICKUP, visitor);
            menu.clicked(5, 0, ContainerInput.PICKUP, visitor);
            menu.clicked(3, 0, ContainerInput.PICKUP, visitor);
            menu.clicked(0, 1, ContainerInput.PICKUP, visitor);
            test.assertTrue(ItemStack.matches(menu.getCarried(), new ItemStack(Items.COBBLESTONE, 64)),
                    "A rejected click must leave the cursor intact");
            menu.clicked(5, 0, ContainerInput.PICKUP, visitor);
            test.assertTrue(menu.getCarried().isEmpty() && visitor.getInventory().countItem(Items.COBBLESTONE) == 36 * 64
                    && gem == stand.getItem(3) && gem.is(reagent) && gem.getCount() == 1
                    && bottle == stand.getItem(0) && stand.getItem(1).isEmpty(), "A blocked click moved stock");
            known(test, brewer);
            known(test, visitor);
        });
        test.runAfterDelay(420, () -> {
            menu.clicked(0, 0, ContainerInput.QUICK_MOVE, visitor);
            test.assertTrue(stand.getItem(3).isEmpty() && ItemStack.matches(stand.getItem(0), result)
                    && menu.getFuel() == menu.getTotalFuel() - 1 && visitor.getInventory().countItem(Items.POTION) == 0,
                    "A full pack must leave the completed brew in place");
            known(test, brewer, sample);
            known(test, visitor);
            visitor.closeContainer();
            test.succeed();
        });
    }

    @GameTest(maxTicks = 460)
    public void identicalBottleSwapCancelsJadeDiscovery(GameTestHelper test) {
        interruptedJade(test, false);
    }

    @GameTest(maxTicks = 460)
    public void sideHopperFuelEditCancelsJadeDiscovery(GameTestHelper test) {
        interruptedJade(test, true);
    }

    // The original gem is spent and the result still matches in both cases.
    // Neither the supplier nor the visitor may learn from a changed batch.
    private static void interruptedJade(GameTestHelper test, boolean hopper) {
        var stand = prepared(test);
        var side = site(test).east();
        if (hopper) test.getLevel().setBlockAndUpdate(side,
                Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.WEST));
        var brewer = actor(test);
        open(test, brewer, site(test), BrewingStandMenu.class);
        put(test, brewer, 3, NewOreItems.JADE);
        brewer.closeContainer();
        var visitor = actor(test);
        var menu = (BrewingStandMenu) open(test, visitor, site(test), BrewingStandMenu.class);
        var gem = stand.getItem(3);
        var bottle = stand.getItem(0);
        test.runAfterDelay(30, () -> {
            test.assertTrue(menu.getBrewingTicks() > 0 && stand.getItem(4).isEmpty(), "Expected an active brew");
            if (hopper) {
                ((HopperBlockEntity) test.getLevel().getBlockEntity(side)).setItem(0, new ItemStack(Items.BLAZE_POWDER));
            } else {
                visitor.getInventory().setItem(0, bottle.copy());
                menu.clicked(0, 0, ContainerInput.SWAP, visitor);
                test.assertTrue(stand.getItem(0) != bottle && ItemStack.matches(stand.getItem(0), bottle)
                        && visitor.getInventory().getItem(0) == bottle, "Expected a genuine bottle exchange");
            }
        });
        test.runAfterDelay(60, () -> {
            if (hopper) test.assertTrue(((HopperBlockEntity) test.getLevel().getBlockEntity(side)).isEmpty()
                    && ItemStack.matches(stand.getItem(4), new ItemStack(Items.BLAZE_POWDER))
                    && stand.getItem(0) == bottle, "Only the reserve fuel should change");
            test.assertTrue(gem == stand.getItem(3) && menu.getBrewingTicks() > 0, "Reagent must remain in place");
            known(test, brewer);
            known(test, visitor);
        });
        test.runAfterDelay(420, () -> {
            test.assertTrue(gem.isEmpty() && stand.getItem(3).isEmpty() && ItemStack.matches(stand.getItem(0), antidoteBottle()),
                    "The changed batch must still produce Antidote");
            known(test, brewer);
            known(test, visitor);
            visitor.closeContainer();
            test.succeed();
        });
    }

    @GameTest(maxTicks = 460)
    public void identicalGemTakeoverDoesNotReassignAnActiveBrew(GameTestHelper test) {
        var stand = prepared(test);
        var first = actor(test);
        open(test, first, site(test), BrewingStandMenu.class);
        put(test, first, 3, NewOreItems.OPAL);
        first.closeContainer();
        var second = actor(test);
        var menu = open(test, second, site(test), BrewingStandMenu.class);
        test.runAfterDelay(30, () -> {
            test.assertTrue(((BrewingStandMenu)menu).getBrewingTicks() > 0, "Expected a running brew");
            var original = stand.getItem(3);
            menu.clicked(3, 0, ContainerInput.QUICK_MOVE, second);
            test.assertTrue(stand.getItem(3).isEmpty() && second.getInventory().countItem(NewOreItems.OPAL) == 1,
                    "Take original");
            put(test, second, 3, NewOreItems.OPAL);
            test.assertTrue(original != stand.getItem(3), "Expected an identical replacement");
            known(test, first);
            known(test, second);
            second.closeContainer();
        });
        test.runAfterDelay(420, () -> {
            test.assertTrue(stand.getItem(3).isEmpty() && ItemStack.matches(stand.getItem(0),
                    PotionContents.createItemStack(Items.POTION, Potions.LUCK)), "Vanilla brew must still finish");
            known(test, first);
            known(test, second);
            test.succeed();
        });
    }

    @GameTest(maxTicks = 460)
    public void oneOpalBrewsThreeBottlesWithoutSharingDiscoveries(GameTestHelper test) {
        var pos = site(test);
        var level = test.getLevel();
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos, Blocks.BREWING_STAND.defaultBlockState());
        var stand = (BrewingStandBlockEntity) level.getBlockEntity(pos);
        var bottles = new Item[]{Items.POTION, Items.SPLASH_POTION, Items.LINGERING_POTION};
        for (int i = 0; i < bottles.length; i++)
            stand.setItem(i, PotionContents.createItemStack(bottles[i], Potions.AWKWARD));
        var gems = new ItemStack(NewOreItems.OPAL, 2);
        test.assertTrue(stand.canPlaceItem(3, gems), "Stand rejected loose opal");
        stand.setItem(3, gems);
        stand.setItem(4, new ItemStack(Items.BLAZE_POWDER));
        test.runAfterDelay(420, () -> {
            test.assertTrue(ItemStack.matches(stand.getItem(3), new ItemStack(NewOreItems.OPAL)),
                    "One opal per batch");
            for (int i = 0; i < bottles.length; i++)
                test.assertTrue(ItemStack.matches(stand.getItem(i), PotionContents.createItemStack(bottles[i], Potions.LUCK)),
                        "Wrong Luck bottle in slot " + i);
            var first = actor(test);
            var menu = open(test, first, pos, BrewingStandMenu.class);
            blockedShift(test, first, 0);
            menu.clicked(0, 0, ContainerInput.QUICK_MOVE, first);
            test.assertTrue(stand.getItem(0).isEmpty() && first.getInventory().countItem(Items.POTION) == 1,
                    "First pickup after freeing space");
            first.closeContainer();
            var second = actor(test);
            var other = open(test, second, pos, BrewingStandMenu.class);
            other.clicked(0, 0, ContainerInput.QUICK_MOVE, second);
            other.clicked(1, 0, ContainerInput.QUICK_MOVE, second);
            test.assertTrue(stand.getItem(1).isEmpty() && stand.getItem(2).is(Items.LINGERING_POTION)
                    && second.getInventory().countItem(Items.POTION) == 0
                    && second.getInventory().countItem(Items.SPLASH_POTION) == 1, "One bottle per pickup");
            test.assertTrue(SampleKnowledge.unknown(second, stand.getItem(3)), "Stand exposed the remaining sample");
            known(test, first);
            known(test, second);
            second.closeContainer();
            test.succeed();
        });
    }

    @GameTest
    public void lastApatiteOnlyLearnsOnAcceptedUse(GameTestHelper test) {
        var pos = site(test);
        var level = test.getLevel();
        level.setBlockAndUpdate(pos.below(), Blocks.FARMLAND.defaultBlockState());
        level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        var player = actor(test);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(FieldMinerals.APATITE));
        var stack = player.getMainHandItem();
        stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
        test.assertTrue(stack.getCount() == 1, "Stone consumed fertilizer");
        known(test, player);
        level.setBlockAndUpdate(pos.below(), Blocks.FARMLAND.defaultBlockState());
        level.setBlockAndUpdate(pos, Blocks.WHEAT.defaultBlockState());
        stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
        var crop = level.getBlockState(pos);
        test.assertTrue(stack.isEmpty() && crop.is(Blocks.WHEAT) && crop.getValue(CropBlock.AGE) > 0,
                "Fertilizer must actually be spent on wheat");
        known(test, player, "apatite");
        test.succeed();
    }
}
