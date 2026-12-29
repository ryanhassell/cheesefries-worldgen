package org.realisticworldgen.fabric;

import java.util.Collections;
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
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class TinStorageGameTests {
    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, path);
    }

    private static CraftingRecipe recipe(GameTestHelper test, String path) {
        var recipes = test.getLevel().getServer().getRecipeManager();
        return (CraftingRecipe) recipes.byKey(ResourceKey.create(Registries.RECIPE, id(path))).orElseThrow().value();
    }

    @GameTest public void nineIngotsRoundTrip(GameTestHelper test) {
        var item = BuiltInRegistries.ITEM.getOptional(id("tin_block")).orElseThrow();
        var ingot = NewOreItems.TIN_INGOT;
        var pack = recipe(test, "tin_block");
        var grid = CraftingInput.of(3, 3, Collections.nCopies(9, new ItemStack(ingot)));
        test.assertTrue(pack.matches(grid, test.getLevel()), "Nine tin ingots");
        test.assertTrue(!pack.matches(CraftingInput.of(3, 3, Collections.nCopies(9,
                new ItemStack(NewOreItems.TIN_NUGGET))), test.getLevel()), "Nuggets skip the ingot");
        var packed = pack.assemble(grid);
        test.assertTrue(ItemStack.matches(packed, new ItemStack(item)), "Expected a single tin block");
        var unpack = recipe(test, "tin_ingot_from_tin_block");
        var one = CraftingInput.of(1, 1, List.of(packed));
        test.assertTrue(unpack.matches(one, test.getLevel()) &&
                ItemStack.matches(unpack.assemble(one), new ItemStack(ingot, 9)), "Return nine ingots");
        test.succeed();
    }

    @GameTest public void survivalPlacementPickAndBreak(GameTestHelper test) {
        var level = test.getLevel();
        var block = BuiltInRegistries.BLOCK.getOptional(id("tin_block")).orElseThrow();
        var item = BuiltInRegistries.ITEM.getOptional(id("tin_block")).orElseThrow();
        test.assertTrue(item instanceof BlockItem bi && bi.getBlock() == block && block.asItem() == item,
                "Registry pairing");
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos.west(2).below(), Blocks.STONE.defaultBlockState());
        player.snapTo(Vec3.atBottomCenterOf(pos.west(2)));
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(item));
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
        player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
        var state = level.getBlockState(pos);
        test.assertTrue(state.is(block) && player.getMainHandItem().isEmpty(), "Place exactly one block");
        test.assertTrue(state.isSolidRender() && !state.isRandomlyTicking() && SaltItem.result(state) == null
                && !state.is(BlockTags.BEACON_BASE_BLOCKS), "Inert full block outside the beacon set");
        test.assertTrue(ItemStack.matches(state.getCloneItemStack(level, pos, false), new ItemStack(item)), "Pick block");
        var pick = new ItemStack(Items.STONE_PICKAXE);
        test.assertTrue(state.requiresCorrectToolForDrops() && state.is(BlockTags.BLOCKS_MOTION_NO_LEAVES)
                && pick.isCorrectToolForDrops(state) && !new ItemStack(Items.WOODEN_PICKAXE).isCorrectToolForDrops(state),
                "Stone pickaxe threshold");
        player.setItemInHand(InteractionHand.MAIN_HAND, pick);
        test.assertTrue(player.gameMode.destroyBlock(pos) && level.getBlockState(pos).isAir(), "Mining failed");
        var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(1));
        test.assertTrue(drops.size() == 1 && ItemStack.matches(drops.getFirst().getItem(), new ItemStack(item)),
                "Mining must return exactly one storage block");
        test.succeed();
    }
}
