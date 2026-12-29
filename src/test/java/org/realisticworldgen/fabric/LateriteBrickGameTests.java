package org.realisticworldgen.fabric;

import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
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
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.ageing.AgeingBlock;
import org.realisticworldgen.fabric.ageing.AgeingRegistry;

public final class LateriteBrickGameTests {
    private static ResourceKey<Recipe<?>> recipe(String name) {
        return ResourceKey.create(Registries.RECIPE, Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, name));
    }

    @GameTest public void cutPlaceAndHarvestLaterite(GameTestHelper test) {
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        var level = test.getLevel();
        var recipes = level.getServer().getRecipeManager();
        var raw = LateriteContent.LATERITE;
        var shapes = AgeingRegistry.shapeSets().stream()
                .filter(set -> set.base.equals("hardened_laterite_bricks")).findFirst().orElseThrow();
        var soft = BuiltInRegistries.BLOCK.getOptional(Identifier.parse("realistic_worldgen:soft_laterite_bricks")).orElseThrow();
        var first = recipe("soft_laterite_bricks_from_laterite_stonecutting");
        var stairs = recipe(shapes.base + "_stairs");
        var book = player.getRecipeBook();
        test.assertTrue(!book.contains(first) && !book.contains(stairs) && !raw.defaultBlockState().isRandomlyTicking(),
                "Natural rock stays unchanged");
        player.getInventory().setItem(2, new ItemStack(raw));
        player.inventoryMenu.broadcastChanges();
        test.assertTrue(book.contains(first), "Laterite unlocks the stonecutter route");
        var saw = (StonecutterRecipe) recipes.byKey(first).orElseThrow().value();
        var input = new SingleRecipeInput(player.getInventory().removeItem(2, 1));
        test.assertTrue(saw.matches(input, level) && ItemStack.matches(saw.assemble(input), new ItemStack(soft)), "Cut 1 to 1");
        var pos = test.absolutePos(new BlockPos(4, 2, 4));
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos.west(2).below(), Blocks.STONE.defaultBlockState());
        player.snapTo(Vec3.atBottomCenterOf(pos.west(2)));
        player.setItemInHand(InteractionHand.MAIN_HAND, saw.assemble(input));
        player.inventoryMenu.broadcastChanges();
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
        player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
        var placed = level.getBlockState(pos);
        test.assertTrue(placed.is(soft) && placed.isRandomlyTicking() && placed.is(BlockTags.MINEABLE_WITH_SHOVEL)
                && player.getMainHandItem().isEmpty() && !book.contains(stairs), "Only soft bricks tick");
        var drops = Block.getDrops(placed, level, pos, null, player, new ItemStack(Items.WOODEN_SHOVEL));
        test.assertTrue(drops.size() == 1 && ItemStack.matches(drops.getFirst(), new ItemStack(soft)), "Soft self-drop");

        // Exercise the registered successor directly, independent of the test structure's roof and random tick speed.
        var cured = ((AgeingBlock<?>) soft).getNext(placed).orElseThrow();
        var pick = new ItemStack(Items.WOODEN_PICKAXE);
        test.assertTrue(cured.is(shapes.baseBlock) && !cured.isRandomlyTicking() && cured.requiresCorrectToolForDrops()
                && pick.isCorrectToolForDrops(cured) && cured.getDestroySpeed(level, pos) > placed.getDestroySpeed(level, pos)
                && SaltItem.result(placed) == null && SaltItem.result(cured) == null, "Permanent stone finish");
        level.setBlockAndUpdate(pos, cured);
        player.setItemInHand(InteractionHand.MAIN_HAND, pick);
        test.assertTrue(player.gameMode.destroyBlock(pos), "Pickaxe harvest");
        var mined = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(1));
        test.assertTrue(mined.size() == 1 && ItemStack.matches(mined.getFirst().getItem(), new ItemStack(shapes.baseBlock)),
                "Exactly one hard brick block");
        player.getInventory().setItem(2, mined.getFirst().getItem().copy());
        mined.getFirst().discard();
        player.inventoryMenu.broadcastChanges();
        test.assertTrue(book.contains(stairs), "Hard brick unlocks shapes");

        var hardInput = new SingleRecipeInput(player.getInventory().getItem(2));
        for (var block : List.of(shapes.stairs, shapes.slab, shapes.wall)) {
            String path = BuiltInRegistries.BLOCK.getKey(block).getPath();
            var key = recipe(path + "_from_" + shapes.base + "_stonecutting");
            var cutter = (StonecutterRecipe) recipes.byKey(key).orElseThrow().value();
            test.assertTrue(book.contains(key) && cutter.matches(hardInput, level)
                    && !cutter.matches(new SingleRecipeInput(new ItemStack(soft)), level)
                    && ItemStack.matches(cutter.assemble(hardInput), new ItemStack(block, block == shapes.slab ? 2 : 1)), path);
            var state = block.defaultBlockState();
            test.assertTrue(!state.isRandomlyTicking() && state.is(BlockTags.MINEABLE_WITH_PICKAXE)
                    && state.requiresCorrectToolForDrops() && pick.isCorrectToolForDrops(state), "Hard shape " + path);
            var loot = Block.getDrops(state, level, pos, null, player, pick);
            test.assertTrue(loot.size() == 1 && ItemStack.matches(loot.getFirst(), new ItemStack(block)), "Loot " + path);
        }
        var slab = shapes.slab.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.DOUBLE);
        var pair = Block.getDrops(slab, level, pos, null, player, pick);
        test.assertTrue(pair.size() == 1 && ItemStack.matches(pair.getFirst(), new ItemStack(shapes.slab, 2))
                && slab.is(BlockTags.SLABS) && shapes.stairs.defaultBlockState().is(BlockTags.STAIRS)
                && shapes.wall.defaultBlockState().is(BlockTags.WALLS), "Double slab and shape tags");
        test.assertTrue(SampleKnowledge.known(player).isEmpty(), "No specimen identification");
        test.succeed();
    }
}
