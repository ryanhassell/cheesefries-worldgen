package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.inventory.AbstractCraftingMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.properties.StairsShape;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.ageing.AgeShape;
import org.realisticworldgen.fabric.ageing.AgeingMetals;
import org.realisticworldgen.fabric.ageing.AgeingRegistry;

/** The registered ladders and the actual salt pile item, in the isolated Fabric test level. */
public final class SaltPatinaGameTests {
    @GameTest public void freshSaltThinsAPath(GameTestHelper test) {
        var level = test.getLevel();
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.snapTo(Vec3.atBottomCenterOf(pos.west(2)));
        var salt = new ItemStack(WorldgenContent.SALT, 2);
        player.setItemInHand(InteractionHand.OFF_HAND, salt);
        for (int i = -2; i <= 3; i++) level.setBlockAndUpdate(pos.east(i).below(), Blocks.STONE.defaultBlockState());
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
        test.assertTrue(player.gameMode.useItemOn(player, level, salt, InteractionHand.OFF_HAND, hit).consumesAction()
                && salt.getCount() == 1, "Place one salt from the off hand");
        var pile = level.getBlockState(pos);
        test.assertTrue(pile.is(WorldgenContent.SALT_PILE) && pile.isRandomlyTicking(), "New dry player pile");
        var snow = Blocks.SNOW.defaultBlockState();
        level.setBlockAndUpdate(pos.east(), snow.setValue(SaltPileBlock.LAYERS, 2));
        level.setBlockAndUpdate(pos.east(2), snow);
        level.setBlockAndUpdate(pos.east(3), snow);
        level.setBlockAndUpdate(pos.north(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos.north(2).below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos.north(2), snow);
        pile.randomTick(level, pos, level.getRandom());
        test.assertTrue(level.getBlockState(pos.east()) == snow && level.getBlockState(pos.east(2)).isAir(),
                "Thin one layer per random tick up to two blocks away");
        test.assertTrue(level.getBlockState(pos.east(3)) == snow && level.getBlockState(pos.north(2)) == snow,
                "Stop at two and respect the wall");
        test.assertTrue(level.getBlockState(pos) == pile && salt.getCount() == 1, "No extra salt cost");
        test.succeed();
    }

    @GameTest public void saltFlatAndDrownedPilesStayQuiet(GameTestHelper test) {
        var level = test.getLevel();
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos.west().below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos.west(), Blocks.SNOW.defaultBlockState());
        var natural = WorldgenContent.SALT_PILE.defaultBlockState();
        for (var pile : List.of(natural, natural.setValue(SaltPileBlock.LAYERS, 8),
                natural.setValue(SaltPileBlock.WATERLOGGED, true),
                natural.setValue(SaltPileBlock.PLACED, true).setValue(SaltPileBlock.WATERLOGGED, true))) {
            level.setBlockAndUpdate(pos, pile);
            test.assertTrue(!pile.isRandomlyTicking(), "Inactive pile scheduled");
            pile.randomTick(level, pos, level.getRandom());
            test.assertTrue(level.getBlockState(pos.west()).is(Blocks.SNOW), "Inactive pile melted snow");
        }
        test.succeed();
    }

    @GameTest public void saltedPathRespectsFrozenSources(GameTestHelper test) {
        var level = test.getLevel();
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        var pile = WorldgenContent.SALT_PILE.defaultBlockState().setValue(SaltPileBlock.PLACED, true);
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos, pile);
        var owned = pos.east().below();
        var dry = pos.west().below();
        level.setBlockAndUpdate(owned, Blocks.WATER.defaultBlockState());
        test.assertTrue(SeasonalIceService.freeze(level, owned, 0)
                && SeasonalIceService.frozenSource(level, owned), "Freeze one known water source");
        level.setBlockAndUpdate(dry, Blocks.BRITTLE_ICE.defaultBlockState());
        level.setBlockAndUpdate(pos.south().below(), Blocks.ICE.defaultBlockState());
        level.setBlockAndUpdate(pos.north().below(), WorldgenContent.SEASONAL_ICE.defaultBlockState());
        level.setBlockAndUpdate(pos.east().north().below(), Blocks.PACKED_ICE.defaultBlockState());
        // Keep blue ice in reach of the pile but clear of the water we expect to keep.
        level.setBlockAndUpdate(pos.west(2), Blocks.BLUE_ICE.defaultBlockState());
        pile.randomTick(level, pos, level.getRandom());
        test.assertTrue(level.getBlockState(owned).is(Blocks.WATER) && !SeasonalIceService.frozenSource(level, owned)
                && SeasonalIceService.entries(level.getChunkAt(owned)).stream().noneMatch(e -> e.at(owned)),
                "Return owned water and retire its seasonal entry");
        test.assertTrue(level.getBlockState(pos.south().below()).is(Blocks.WATER)
                && level.getBlockState(pos.north().below()).is(Blocks.WATER), "Thaw normal and legacy ice");
        test.assertTrue(level.getBlockState(dry).is(Blocks.BRITTLE_ICE)
                && level.getBlockState(pos.east().north().below()).is(Blocks.PACKED_ICE)
                && level.getBlockState(pos.west(2)).is(Blocks.BLUE_ICE), "Preserve other ice");
        test.succeed();
    }

    @GameTest public void saltRespectsBlueIceContact(GameTestHelper test) {
        var level = test.getLevel();
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        var pile = WorldgenContent.SALT_PILE.defaultBlockState().setValue(SaltPileBlock.PLACED, true);
        var frozen = pos.north().below();
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos, pile);
        level.setBlockAndUpdate(frozen.west(), Blocks.BLUE_ICE.defaultBlockState());
        level.setBlockAndUpdate(frozen, WorldgenContent.SEASONAL_ICE.defaultBlockState());
        test.assertTrue(level.getBlockState(frozen).is(WorldgenContent.SEASONAL_ICE), "Start with legacy ice");
        pile.randomTick(level, pos, level.getRandom());
        test.assertTrue(level.getBlockState(frozen).is(Blocks.BRITTLE_ICE)
                && !SeasonalIceService.frozenSource(level, frozen), "Vanilla blue ice refreezes the meltwater");
        pile.randomTick(level, pos, level.getRandom());
        test.assertTrue(level.getBlockState(frozen).is(Blocks.BRITTLE_ICE)
                && level.getBlockState(frozen.west()).is(Blocks.BLUE_ICE), "Salt respects the new nonseasonal ice");
        test.succeed();
    }


    @GameTest public void leadBloomAndRecovery(GameTestHelper test) {
        var level = test.getLevel();
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.snapTo(Vec3.atBottomCenterOf(pos.west(2)));
        var lead = AgeingRegistry.sets().stream().filter(set -> set.metal() == AgeingMetals.LEAD).findFirst().orElseThrow();
        var dull = lead.block(1, AgeShape.BLOCK, false);
        var trigger = AgeingMetals.LEAD.trigger();
        level.setBlockAndUpdate(pos.above(2), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos, dull.defaultBlockState());
        test.assertTrue(trigger.holds(level, pos, 0) && !trigger.holds(level, pos, 1), "Dry lead stops at dull");
        level.setBlockAndUpdate(pos.east(), Blocks.WATER.defaultBlockState());
        test.assertTrue(trigger.holds(level, pos, 1), "Water against a side permits bloom");
        level.setBlockAndUpdate(pos.east(), Blocks.AIR.defaultBlockState());

        var hand = InteractionHand.OFF_HAND;
        player.setItemInHand(hand, new ItemStack(Items.HONEYCOMB));
        test.assertTrue(use(player, pos, Direction.WEST).consumesAction() && player.getItemInHand(hand).isEmpty()
                && level.getBlockState(pos).is(lead.block(1, AgeShape.BLOCK, true)), "Wax must keep the current finish");
        var salt = new ItemStack(WorldgenContent.SALT, 2);
        player.setItemInHand(hand, salt);
        test.assertTrue(!use(player, pos, Direction.WEST).consumesAction() && salt.getCount() == 2, "Wax rejects salt");
        player.setItemInHand(hand, new ItemStack(Items.IRON_AXE));
        test.assertTrue(use(player, pos, Direction.WEST).consumesAction() && level.getBlockState(pos).is(dull),
                "First axe use removes only wax");
        var bright = lead.block(0, AgeShape.BLOCK, false);
        test.assertTrue(use(player, pos, Direction.WEST).consumesAction() && level.getBlockState(pos).is(bright),
                "Second axe use recovers the storage block");
        var state = level.getBlockState(pos);
        var pick = new ItemStack(Items.STONE_PICKAXE);
        test.assertTrue(pick.isCorrectToolForDrops(state) && !new ItemStack(Items.WOODEN_PICKAXE).isCorrectToolForDrops(state),
                "Lead needs a stone pick or better");
        var drops = Block.getDrops(state, level, pos, null, player, pick);
        test.assertTrue(drops.size() == 1 && drops.getFirst().is(bright.asItem()) && drops.getFirst().getCount() == 1,
                "Recovered block drops exactly once");

        var top = lead.block(1, AgeShape.SLAB, false).defaultBlockState()
                .setValue(SlabBlock.TYPE, SlabType.TOP).setValue(SlabBlock.WATERLOGGED, true);
        level.setBlockAndUpdate(pos, top);
        test.assertTrue(trigger.holds(level, pos, 1), "Water in the slab permits bloom");
        player.setItemInHand(hand, salt);
        var bloom = lead.block(2, AgeShape.SLAB, false).withPropertiesOf(top);
        test.assertTrue(use(player, pos, Direction.WEST).consumesAction() && level.getBlockState(pos) == bloom
                && salt.getCount() == 1, "One salt preserves slab half and water");
        test.assertTrue(!use(player, pos, Direction.WEST).consumesAction() && level.getBlockState(pos) == bloom
                && salt.getCount() == 1, "Bloom cannot consume another salt");
        test.succeed();
    }

    @GameTest public void onlyBrightLeadStorageReturnsIngots(GameTestHelper test) {
        var level = test.getLevel();
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(pos, Workshop.KILN.defaultBlockState());
        var kiln = (Kiln)level.getBlockEntity(pos);
        var recipes = level.getServer().getRecipeManager();
        var lead = AgeingRegistry.sets().stream().filter(set -> set.metal() == AgeingMetals.LEAD).findFirst().orElseThrow();
        var storage = lead.block(0, AgeShape.BLOCK, false);
        test.assertTrue(lead.entries().size() == 24 && !Workshop.cuts(new ItemStack(Items.OAK_LOG)).isEmpty()
                && kiln.canPlaceItem(0, new ItemStack(Items.SAND)) && kiln.canPlaceItem(1, new ItemStack(Items.COAL))
                && recipes.getRecipeFor(RecipeType.BLASTING, new SingleRecipeInput(new ItemStack(NewOreItems.RAW_LEAD)), level).isPresent(),
                "Lead ladder, log cuts, firing inputs and raw lead blasting are active");
        for (var entry : lead.entries()) {
            var stack = new ItemStack(entry.block());
            test.assertTrue(Workshop.cuts(stack).isEmpty() && !kiln.canPlaceItemThroughFace(0, stack, Direction.UP)
                    && !kiln.canPlaceItemThroughFace(1, stack, Direction.NORTH) && !FluxBlastFurnaceMenu.isFlux(stack),
                    "Building lead cannot feed the woodcutter, kiln or flux slot: " + entry.name());
            var input = new SingleRecipeInput(stack);
            test.assertTrue(recipes.getRecipeFor(RecipeType.SMELTING, input, level).isEmpty()
                    && recipes.getRecipeFor(RecipeType.BLASTING, input, level).isEmpty(),
                    "No smelting recovery for " + entry.name());
            var grid = CraftingInput.of(1, 1, List.of(stack));
            var result = recipes.getRecipeFor(RecipeType.CRAFTING, grid, level)
                    .map(recipe -> recipe.value().assemble(grid)).orElse(ItemStack.EMPTY);
            var expected = entry.block() == storage ? new ItemStack(NewOreItems.LEAD_INGOT, 9) : ItemStack.EMPTY;
            test.assertTrue(ItemStack.matches(expected, result), "Wrong single-item recovery for " + entry.name());
        }
        test.succeed();
    }

    @GameTest public void registeredMetals(GameTestHelper test) {
        int bronze = 0, silver = 0;
        for (var set : AgeingRegistry.sets()) {
            for (var entry : set.entries()) {
                if (set.metal() == AgeingMetals.SILVER) {
                    test.assertTrue(SaltItem.result(entry.block().defaultBlockState()) == null, "Silver must not take patina");
                    silver++;
                }
                if (set.metal() != AgeingMetals.BRONZE) continue;
                bronze++;
                var next = entry.waxed() || entry.stage() == 2 ? entry.block() : set.block(entry.stage() + 1, entry.shape(), false);
                for (var state : entry.block().getStateDefinition().getPossibleStates()) {
                    test.assertTrue(SaltItem.result(state) == next.withPropertiesOf(state), "Wrong patina for " + state);
                }
            }
        }
        test.assertTrue(bronze == 24 && silver == 24, "Missing metal ladder");
        test.succeed();
    }

    private static InteractionResult use(ServerPlayer player, BlockPos pos, Direction face) {
        var hit = new BlockHitResult(Vec3.atCenterOf(pos).relative(face, .5), face, pos, false);
        var hand = InteractionHand.OFF_HAND;
        return player.getItemInHand(hand).useOn(new UseOnContext(player, hand, hit));
    }

    @GameTest public void preserveUnspentSaltWhenLeavingCraftingTable(GameTestHelper test) {
        interruptSalting(test, false, false);
    }

    @GameTest public void preserveSaltedMealWhenLeavingInventory(GameTestHelper test) {
        interruptSalting(test, true, true);
    }

    @GameTest public void paidSaltedMealFollowsDeathLootBeforeTableBreaks(GameTestHelper test) {
        interruptSalting(test, false, true);
    }

    private static void interruptSalting(GameTestHelper test, boolean pocket, boolean take) {
        var level = test.getLevel();
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.snapTo(Vec3.atBottomCenterOf(pos.above()));
        if (!pocket) {
            level.setBlockAndUpdate(pos, Blocks.CRAFTING_TABLE.defaultBlockState());
            player.openMenu(level.getBlockState(pos).getMenuProvider(level, pos));
            test.assertTrue(player.containerMenu instanceof CraftingMenu, "Expected crafting table");
        }
        var menu = (AbstractCraftingMenu) player.containerMenu;
        var beef = new ItemStack(Items.COOKED_BEEF);
        var salt = new ItemStack(WorldgenContent.SALT);
        var meal = new ItemStack(SaltedFoods.items().get("salted_cooked_beef"));
        player.getInventory().setItem(8, salt.copy());
        menu.setCarried(beef.copy());
        menu.clicked(1, 0, ContainerInput.PICKUP, player);
        test.assertTrue(!FieldTransfers.active(menu), "Salt in the hotbar alone must not opt in");
        menu.setCarried(player.getInventory().removeItemNoUpdate(8));
        int last = pocket ? 4 : 9;
        menu.clicked(last, 0, ContainerInput.PICKUP, player);
        test.assertTrue(menu.getCarried().isEmpty() && ItemStack.matches(menu.getResultSlot().getItem(), meal),
                "Expected salted steak preview");
        if (take) {
            menu.clicked(0, 0, ContainerInput.PICKUP, player);
            test.assertTrue(ItemStack.matches(menu.getCarried(), meal)
                    && menu.getInputGridSlots().stream().noneMatch(slot -> slot.hasItem()), "Both ingredients paid once");
        }
        boolean death = !pocket && take;
        boolean drop = death && !level.getGameRules().get(net.minecraft.world.level.gamerules.GameRules.KEEP_INVENTORY);
        if (death) {
            player.setHealth(0);
            player.die(player.damageSources().generic());
            level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        } else {
            player.disconnect();
        }
        test.assertTrue(player.containerMenu == player.inventoryMenu && menu.getCarried().isEmpty()
                && menu.getInputGridSlots().stream().noneMatch(slot -> slot.hasItem()), "Settle owned stacks before save or loot");
        menu.removed(player);
        var loose = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                player.getBoundingBox().inflate(3));
        for (var stack : List.of(beef, salt, meal)) {
            int saved = player.getInventory().countItem(stack.getItem());
            int ground = loose.stream().map(net.minecraft.world.entity.item.ItemEntity::getItem)
                    .filter(s -> s.is(stack.getItem())).mapToInt(ItemStack::getCount).sum();
            int owned = (stack == meal) == take ? 1 : 0;
            test.assertTrue(saved == (drop ? 0 : owned) && ground == (drop ? owned : 0),
                    "Expected exact item accounting for " + stack);
        }
        test.succeed();
    }

    @GameTest public void oneSaltPerStep(GameTestHelper test) {
        var level = test.getLevel();
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.snapTo(Vec3.atBottomCenterOf(pos.west(2)));
        var salt = new ItemStack(WorldgenContent.SALT, 6);
        player.setItemInHand(InteractionHand.OFF_HAND, salt);
        var bronze = AgeingRegistry.sets().stream().filter(set -> set.metal() == AgeingMetals.BRONZE).findFirst().orElseThrow();
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
            level.setBlockAndUpdate(pos.offset(x, 2, z), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos, bronze.block(0, AgeShape.BLOCK, false).defaultBlockState());
        for (int stage = 1; stage <= 2; stage++) {
            test.assertTrue(use(player, pos, Direction.WEST).consumesAction(), "Salt must work under a roof");
            test.assertTrue(level.getBlockState(pos).is(bronze.block(stage, AgeShape.BLOCK, false))
                    && salt.getCount() == 6 - stage, "Skipped stage or wrong salt cost");
        }

        var copper = Blocks.COPPER_BLOCK;
        for (var block : List.of(bronze.block(2, AgeShape.BLOCK, false),
                bronze.block(0, AgeShape.BLOCK, true), copper.waxed().unaffected(), copper.weathering().oxidized())) {
            level.setBlockAndUpdate(pos, block.defaultBlockState());
            test.assertTrue(!use(player, pos, Direction.UP).consumesAction() && salt.getCount() == 4
                    && level.getBlockState(pos).is(block) && level.getBlockState(pos.above()).isAir(), "Inert hit placed a pile or aged");
        }
        level.setBlockAndUpdate(pos, copper.weathering().unaffected().defaultBlockState());
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        test.assertTrue(!salt.useOn(UseOnContext.nonPlayer(level, salt, hit)).consumesAction()
                && salt.getCount() == 4 && level.getBlockState(pos).is(copper.weathering().unaffected()), "Missing player");
        var stale = new UseOnContext(level, player, InteractionHand.OFF_HAND, salt.copy(), hit);
        test.assertTrue(WorldgenContent.SALT.useOn(stale) == InteractionResult.FAIL, "Copied hand accepted");
        for (var mode : List.of(GameType.ADVENTURE, GameType.SPECTATOR)) {
            player.setGameMode(mode);
            var context = new UseOnContext(player, InteractionHand.OFF_HAND, hit);
            test.assertTrue(WorldgenContent.SALT.useOn(context) == InteractionResult.FAIL && salt.getCount() == 4
                    && level.getBlockState(pos).is(copper.weathering().unaffected()), "Unauthorized use in " + mode);
        }
        player.setGameMode(GameType.SURVIVAL);
        test.assertTrue(use(player, pos, Direction.UP).consumesAction() && salt.getCount() == 3
                && level.getBlockState(pos).is(copper.weathering().exposed()), "Copper did not advance once");
        player.setGameMode(GameType.CREATIVE);
        test.assertTrue(use(player, pos, Direction.UP).consumesAction() && salt.getCount() == 3
                && level.getBlockState(pos).is(copper.weathering().weathered()), "Creative cost or stage");
        player.setGameMode(GameType.SURVIVAL);
        var missing = pos.offset(262144, 0, 0);
        var chunks = level.getChunkSource();
        int cx = missing.getX() >> 4, cz = missing.getZ() >> 4;
        test.assertTrue(chunks.getChunkNow(cx, cz) == null, "Expected an unloaded control");
        test.assertTrue(use(player, missing, Direction.UP) == InteractionResult.FAIL && salt.getCount() == 3
                && chunks.getChunkNow(cx, cz) == null, "Unloaded target was read or charged");
        level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        test.assertTrue(use(player, pos, Direction.UP).consumesAction() && salt.getCount() == 2
                && level.getBlockState(pos.above()).is(WorldgenContent.SALT_PILE), "Normal salt placement broken");
        test.succeed();
    }

    @GameTest public void useFromEitherHandOnWetSlab(GameTestHelper test) {
        var level = test.getLevel();
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.getInventory().clearContent();
        player.snapTo(Vec3.atBottomCenterOf(pos.west(2)));
        var slab = Blocks.CUT_COPPER_SLAB.weathering();
        var wet = slab.unaffected().defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP)
                .setValue(SlabBlock.WATERLOGGED, true);
        level.setBlockAndUpdate(pos, wet);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos).relative(Direction.UP, .5), Direction.UP, pos, false);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(WorldgenContent.SALT));
        player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(WorldgenContent.SALT));

        var main = player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
        test.assertTrue(main.consumesAction() && player.getMainHandItem().isEmpty()
                && player.getOffhandItem().is(WorldgenContent.SALT) && player.getOffhandItem().getCount() == 1
                && level.getBlockState(pos) == slab.exposed().withPropertiesOf(wet)
                && level.getBlockState(pos.above()).isAir(), "First click must spend only the main hand on the wet top slab");

        var pass = player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
        test.assertTrue(pass == InteractionResult.PASS && level.getBlockState(pos) == slab.exposed().withPropertiesOf(wet),
                "Second click must pass through the empty main hand");
        var off = player.gameMode.useItemOn(player, level, player.getOffhandItem(), InteractionHand.OFF_HAND, hit);
        test.assertTrue(off.consumesAction() && player.getMainHandItem().isEmpty() && player.getOffhandItem().isEmpty()
                && level.getBlockState(pos) == slab.weathered().withPropertiesOf(wet)
                && level.getBlockState(pos.above()).isAir(), "Second click must spend only the offhand and retain slab properties");
        test.succeed();
    }

    @GameTest public void saltAndRestoreBuildingFinishes(GameTestHelper test) {
        var level = test.getLevel();
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.getInventory().clearContent();
        level.setBlockAndUpdate(pos.west(2).below(), Blocks.STONE.defaultBlockState());
        // Leave a valid pile site against the clicked face to catch accidental placement.
        level.setBlockAndUpdate(pos.west().below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos.above(2), Blocks.STONE.defaultBlockState());
        player.snapTo(Vec3.atBottomCenterOf(pos.west(2)));
        for (var family : List.of(Blocks.COPPER_BLOCK, Blocks.CUT_COPPER, Blocks.CUT_COPPER_SLAB, Blocks.CUT_COPPER_STAIRS)) {
            var bare = family.weathering();
            var wax = family.waxed();
            checkFinish(test, player, pos,
                    List.of(bare.unaffected(), bare.exposed(), bare.weathered(), bare.oxidized()),
                    List.of(wax.unaffected(), wax.exposed(), wax.weathered(), wax.oxidized()));
        }
        for (var metal : List.of(AgeingMetals.BRONZE, AgeingMetals.LEAD)) {
            var set = AgeingRegistry.sets().stream().filter(s -> s.metal() == metal).findFirst().orElseThrow();
            var stages = java.util.stream.IntStream.range(0, metal.stageCount()).boxed().toList();
            for (var shape : AgeShape.values()) {
                checkFinish(test, player, pos, stages.stream().map(i -> set.block(i, shape, false)).toList(),
                        stages.stream().map(i -> set.block(i, shape, true)).toList());
            }
        }
        var salt = new ItemStack(WorldgenContent.SALT);
        player.setItemInHand(InteractionHand.MAIN_HAND, salt);
        level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        var hit = new BlockHitResult(Vec3.atLowerCornerOf(pos).add(0, .75, .5), Direction.WEST, pos, false);
        test.assertTrue(player.gameMode.useItemOn(player, level, salt, InteractionHand.MAIN_HAND, hit).consumesAction()
                && salt.isEmpty() && level.getBlockState(pos.west()).is(WorldgenContent.SALT_PILE),
                "The same side click on plain stone must place a pile");
        test.succeed();
    }

    private static void checkFinish(GameTestHelper test, ServerPlayer player, BlockPos pos,
                                    List<Block> bare, List<Block> wax) {
        var level = test.getLevel();
        level.setBlockAndUpdate(pos.east(), Blocks.AIR.defaultBlockState());
        var start = bare.getFirst().defaultBlockState();
        if (start.getBlock() instanceof SlabBlock)
            start = start.setValue(SlabBlock.TYPE, SlabType.TOP).setValue(SlabBlock.WATERLOGGED, true);
        if (start.getBlock() instanceof StairBlock)
            start = start.setValue(StairBlock.FACING, Direction.EAST).setValue(StairBlock.HALF, Half.TOP);
        level.setBlockAndUpdate(pos, start);
        if (start.getBlock() instanceof StairBlock) {
            // A real neighbour sustains the corner through shape updates.
            level.setBlockAndUpdate(pos.east(), Blocks.STONE_STAIRS.defaultBlockState()
                    .setValue(StairBlock.FACING, Direction.NORTH).setValue(StairBlock.HALF, Half.TOP));
            start = start.setValue(StairBlock.SHAPE, StairsShape.OUTER_LEFT);
        }
        test.assertTrue(level.getBlockState(pos) == start, "Bad geometry fixture " + start);

        // The exposed upper half of the west face exists on every shape here.
        var hit = new BlockHitResult(Vec3.atLowerCornerOf(pos).add(0, .75, .5), Direction.WEST, pos, false);
        var salt = new ItemStack(WorldgenContent.SALT, bare.size());
        var comb = new ItemStack(Items.HONEYCOMB, bare.size());
        var axe = new ItemStack(Items.IRON_AXE);
        for (int i = 0; i < bare.size(); i++) {
            var current = bare.get(i).withPropertiesOf(start);
            var sealed = wax.get(i).withPropertiesOf(start);
            checkClick(test, player, hit, comb, true, sealed);
            checkClick(test, player, hit, salt, false, sealed);
            checkClick(test, player, hit, axe, true, current);
            boolean advances = i + 1 < bare.size();
            checkClick(test, player, hit, salt, advances, advances ? bare.get(i + 1).withPropertiesOf(start) : current);
        }
        test.assertTrue(salt.getCount() == 1 && comb.isEmpty(), "Wrong material total for " + start);
        for (int i = bare.size() - 2; i >= 0; i--)
            checkClick(test, player, hit, axe, true, bare.get(i).withPropertiesOf(start));
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
    }

    private static void checkClick(GameTestHelper test, ServerPlayer player, BlockHitResult hit, ItemStack stack,
                                   boolean success, BlockState expected) {
        var level = test.getLevel();
        var hand = InteractionHand.MAIN_HAND;
        player.setItemInHand(hand, stack);
        int cost = success && !stack.is(Items.IRON_AXE) ? 1 : 0;
        int remaining = stack.getCount() - cost;
        var result = player.gameMode.useItemOn(player, level, stack, hand, hit);
        test.assertTrue(result.consumesAction() == success && player.getMainHandItem().getCount() == remaining
                && level.getBlockState(hit.getBlockPos()) == expected
                && level.getBlockState(hit.getBlockPos().west()).isAir(),
                "After " + stack.getItem() + " expected " + expected + " and " + remaining + " left, got "
                        + level.getBlockState(hit.getBlockPos()) + " and " + player.getMainHandItem());
    }

    @GameTest public void saltLeavesBothDoorHalvesToVanilla(GameTestHelper test) {
        var level = test.getLevel();
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.snapTo(Vec3.atBottomCenterOf(pos.north(2)));
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(WorldgenContent.SALT));
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        var lower = Blocks.COPPER_DOOR.weathering().unaffected().defaultBlockState()
                .setValue(DoorBlock.FACING, Direction.NORTH).setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER);
        var upper = lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);
        for (var target : List.of(pos, pos.above())) {
            level.setBlock(pos, lower, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            level.setBlockAndUpdate(pos.above(), upper);
            var shape = level.getBlockState(target).getShape(level, target).bounds();
            var point = Vec3.atLowerCornerOf(target).add(.5, .5, shape.minZ);
            var hit = new BlockHitResult(point, Direction.NORTH, target, false);
            var use = player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
            test.assertTrue(use.consumesAction() && player.getMainHandItem().is(WorldgenContent.SALT)
                    && player.getMainHandItem().getCount() == 1
                    && level.getBlockState(pos) == lower.setValue(DoorBlock.OPEN, true)
                    && level.getBlockState(pos.above()) == upper.setValue(DoorBlock.OPEN, true),
                    "Both halves must open together without patina or salt cost at " + target);
        }
        test.succeed();
    }
}
