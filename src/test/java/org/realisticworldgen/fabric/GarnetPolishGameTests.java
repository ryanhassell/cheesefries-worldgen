package org.realisticworldgen.fabric;

import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.crafting.StonecutterRecipe;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.ageing.AgeingRegistry;
import org.realisticworldgen.fabric.ageing.GarnetPolish;

public final class GarnetPolishGameTests {
    private static final List<String> BASES = List.of("polished_jaspilite", "schist_flagstone");

    private static Identifier id(String name) {
        return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, name);
    }

    private static ResourceKey<Recipe<?>> recipe(String name) {
        return ResourceKey.create(Registries.RECIPE, id(name));
    }

    private static void recipes(GameTestHelper test, ServerPlayer player, boolean visible) {
        for (String base : BASES)
            test.assertTrue(player.getRecipeBook().contains(recipe("workshop/" + base)) == visible, base);
    }

    private static ServerPlayer open(GameTestHelper test, Block table) {
        var player = test.makeMockServerPlayerInLevel();
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        var level = test.getLevel();
        level.setBlockAndUpdate(pos, table.defaultBlockState());
        level.setBlockAndUpdate(pos.west().below(), Blocks.STONE.defaultBlockState());
        player.setGameMode(GameType.SURVIVAL);
        player.snapTo(Vec3.atBottomCenterOf(pos.west()));
        player.getInventory().clearContent();
        var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(-.5, 0, 0), Direction.WEST, pos, false);
        player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
        test.assertTrue(!player.hasInfiniteMaterials() && SampleKnowledge.known(player).isEmpty(), "Fresh survival player");
        return player;
    }

    private static void put(ServerPlayer player, int slot, ItemStack item) {
        var menu = player.containerMenu;
        if (!menu.getCarried().isEmpty() || menu.getSlot(slot).hasItem()) throw new AssertionError("Occupied slot");
        menu.setCarried(item);
        menu.clicked(slot, 0, ContainerInput.PICKUP, player);
        if (!menu.getCarried().isEmpty()) throw new AssertionError("Input rejected");
    }

    @GameTest public void testUnlocksAndOldDiscoveryCatchUp(GameTestHelper test) {
        var player = open(test, ProspectorContent.TABLE);
        var table = (ProspectorMenu) player.containerMenu;
        // Receiving finished masonry unlocks only its shapes, never the abrasive.
        for (String base : BASES) {
            player.getInventory().setItem(2, new ItemStack(BuiltInRegistries.ITEM.getOptional(id(base)).orElseThrow()));
            player.inventoryMenu.broadcastChanges();
            for (String suffix : List.of("_slab", "_stairs", "_wall")) {
                test.assertTrue(player.getRecipeBook().contains(recipe(base + suffix))
                        && player.getRecipeBook().contains(recipe(base + suffix + "_from_" + base + "_stonecutting")),
                        "Missing shape recipes for " + base + suffix);
            }
        }
        put(player, 0, new ItemStack(NewOreItems.GARNET));
        put(player, 1, new ItemStack(Items.FLINT));
        GarnetPolish.unlock(player);
        recipes(test, player, false);
        test.assertTrue(table.clickMenuButton(player, ProspectorMenu.STUDY)
                && table.getSlot(0).getItem().is(NewOreItems.GARNET) && table.getSlot(1).getItem().is(Items.FLINT)
                && SampleKnowledge.known(player).equals(Set.of("garnet")), "Test without spending the abrasive");
        recipes(test, player, true);
        // Simulate an existing player whose garnet record predates these recipes.
        var manager = test.getLevel().getServer().getRecipeManager();
        for (String base : BASES) player.resetRecipes(List.of(manager.byKey(recipe("workshop/" + base)).orElseThrow()));
        recipes(test, player, false);
        GarnetPolish.unlock(player);
        GarnetPolish.unlock(player);
        recipes(test, player, true);
        player.closeContainer();
        test.succeed();
    }

    @GameTest public void actualCraftConsumesExactlyOneGem(GameTestHelper test) {
        var player = open(test, Blocks.CRAFTING_TABLE);
        var menu = (CraftingMenu) player.containerMenu;
        var stone = JaspiliteContent.JASPILITE;
        var gem = NewOreItems.GARNET;
        for (int i = 1; i <= 9; i++) put(player, i, i == 5 ? new ItemStack(gem, 2) : new ItemStack(stone));
        var result = BuiltInRegistries.ITEM.getOptional(id("polished_jaspilite")).orElseThrow();
        test.assertTrue(ItemStack.matches(menu.getSlot(0).getItem(), new ItemStack(result, 8)), "Eight-block preview");
        for (int i = 0; i < 36; i++) player.getInventory().setItem(i, new ItemStack(Items.STONE, 64));
        menu.clicked(0, 0, ContainerInput.QUICK_MOVE, player);
        recipes(test, player, false);
        test.assertTrue(menu.getSlot(5).getItem().getCount() == 2 && SampleKnowledge.unknown(player, menu.getSlot(5).getItem()),
                "Preview and blocked shift-click must not identify garnet");
        player.getInventory().clearContent();
        menu.clicked(0, 0, ContainerInput.QUICK_MOVE, player);
        test.assertTrue(player.getInventory().countItem(result) == 8 && !menu.getSlot(0).hasItem()
                && ItemStack.matches(menu.getSlot(5).getItem(), new ItemStack(gem))
                && SampleKnowledge.known(player).equals(Set.of("garnet")), "One committed batch");
        for (int i = 1; i <= 9; i++) if (i != 5) test.assertTrue(!menu.getSlot(i).hasItem(), "Stone left behind");
        recipes(test, player, true);
        player.closeContainer();
        test.succeed();
    }

    @GameTest public void rejoinSlabsWithoutDiscoveringTheAbrasive(GameTestHelper test) {
        var player = open(test, Blocks.CRAFTING_TABLE);
        var menu = (CraftingMenu) player.containerMenu;
        var bag = player.getInventory();
        for (String base : BASES) {
            var slab = BuiltInRegistries.ITEM.getOptional(id(base + "_slab")).orElseThrow();
            var block = BuiltInRegistries.ITEM.getOptional(id(base)).orElseThrow();
            var join = recipe(base + "_from_slabs");
            test.assertTrue(!player.getRecipeBook().contains(join), "Unexpected earlier unlock " + base);
            bag.setItem(2, new ItemStack(slab, 2));
            player.inventoryMenu.broadcastChanges();
            test.assertTrue(player.getRecipeBook().contains(join), "Missing slab unlock " + base);
            put(player, 1, bag.removeItem(2, 1));
            test.assertTrue(!menu.getSlot(0).hasItem(), "One slab cannot restore a block");
            put(player, 5, bag.removeItem(2, 1));
            test.assertTrue(ItemStack.matches(menu.getSlot(0).getItem(), new ItemStack(block)), "Preview " + base);
            menu.clicked(0, 0, ContainerInput.QUICK_MOVE, player);
            test.assertTrue(!menu.getSlot(1).hasItem() && !menu.getSlot(5).hasItem()
                    && bag.countItem(slab) == 0 && bag.countItem(block) == 1, "Recovery cost " + base);
            recipes(test, player, false);
            test.assertTrue(SampleKnowledge.known(player).isEmpty(), "Masonry taught a mineral");
        }
        player.closeContainer();
        test.succeed();
    }

    @GameTest public void registeredSetsCutAndDropThemselves(GameTestHelper test) {
        var level = test.getLevel();
        var pick = new ItemStack(Items.WOODEN_PICKAXE);
        var pos = test.absolutePos(new BlockPos(2, 2, 2));
        for (String base : BASES) {
            var set = AgeingRegistry.shapeSets().stream().filter(s -> s.base.equals(base)).findFirst().orElseThrow();
            for (var block : List.of(set.baseBlock, set.slab, set.stairs, set.wall)) {
                var state = block.defaultBlockState();
                test.assertTrue(state.is(BlockTags.MINEABLE_WITH_PICKAXE) && state.is(BlockTags.BLOCKS_MOTION_NO_LEAVES)
                        && state.requiresCorrectToolForDrops() && pick.isCorrectToolForDrops(state), "Mining " + block);
                var drops = Block.getDrops(state, level, pos, null, null, pick);
                test.assertTrue(drops.size() == 1 && ItemStack.matches(drops.getFirst(), new ItemStack(block)), "Loot " + block);
                if (block == set.baseBlock) continue;
                String id = BuiltInRegistries.BLOCK.getKey(block).getPath();
                var cut = level.getServer().getRecipeManager().byKey(recipe(id + "_from_" + base + "_stonecutting")).orElseThrow();
                var in = new SingleRecipeInput(new ItemStack(set.baseBlock));
                test.assertTrue(cut.value() instanceof StonecutterRecipe saw && saw.matches(in, level)
                        && ItemStack.matches(saw.assemble(in), new ItemStack(block, block == set.slab ? 2 : 1)), id);
            }
            var both = set.slab.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.DOUBLE);
            var loot = Block.getDrops(both, level, pos, null, null, pick);
            test.assertTrue(loot.size() == 1 && ItemStack.matches(loot.getFirst(), new ItemStack(set.slab, 2))
                    && both.is(BlockTags.SLABS) && set.stairs.defaultBlockState().is(BlockTags.STAIRS)
                    && set.wall.defaultBlockState().is(BlockTags.WALLS), base);
        }
        test.succeed();
    }
}
