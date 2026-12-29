package org.realisticworldgen.fabric;

import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class KaolinGameTests {
    @GameTest public void clayToFiredBlock(GameTestHelper test) {
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        var level = test.getLevel();
        var pos = test.absolutePos(new BlockPos(2,2,2));
        var raw = KaolinContent.KAOLIN;
        var recipe = ResourceKey.create(Registries.RECIPE, Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "polished_kaolin"));
        test.assertTrue(!player.getRecipeBook().contains(recipe), "Fresh recipe book");
        var drops = Block.getDrops(raw.defaultBlockState(), level, pos, null, player, new ItemStack(Items.WOODEN_SHOVEL));
        test.assertTrue(drops.size() == 1 && ItemStack.matches(drops.getFirst(), new ItemStack(raw)), "Whole clay block");
        player.getInventory().setItem(2, drops.getFirst());
        player.inventoryMenu.broadcastChanges();
        test.assertTrue(player.getRecipeBook().contains(recipe), "Firing recipe on clay pickup");
        level.setBlockAndUpdate(pos, Blocks.FURNACE.defaultBlockState());
        var furnace = (AbstractFurnaceBlockEntity) level.getBlockEntity(pos);
        furnace.setItem(0, player.getInventory().removeItem(2,1));
        furnace.setItem(1, new ItemStack(Items.COAL));
        for (int i=0; i<200; i++) AbstractFurnaceBlockEntity.serverTick(level, pos, level.getBlockState(pos), furnace);
        test.assertTrue(furnace.getItem(0).isEmpty() && furnace.getItem(1).isEmpty()
                && ItemStack.matches(furnace.getItem(2), new ItemStack(KaolinContent.SETS.get(1).baseBlock)), "One polished block");
        var target = test.absolutePos(new BlockPos(4,2,4));
        level.setBlockAndUpdate(target.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(target.west(2).below(), Blocks.STONE.defaultBlockState());
        player.snapTo(Vec3.atBottomCenterOf(target.west(2)));
        player.setItemInHand(InteractionHand.MAIN_HAND, furnace.removeItem(2,1));
        player.inventoryMenu.broadcastChanges();
        test.assertTrue(player.getRecipeBook().contains(ResourceKey.create(Registries.RECIPE,
                Identifier.fromNamespaceAndPath(RealisticWorldgen.ID, "kaolin_bricks"))), "Brick recipe after firing");
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(target), Direction.UP, target.below(), false);
        player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
        var placed = level.getBlockState(target);
        var expected = new ItemStack(KaolinContent.SETS.get(1).baseBlock);
        test.assertTrue(placed.is(KaolinContent.SETS.get(1).baseBlock) && placed.isSolidRender()
                && player.getMainHandItem().isEmpty() && ItemStack.matches(placed.getCloneItemStack(level,target,false), expected),
                "Place the fired cube and pick it");
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.WOODEN_PICKAXE));
        test.assertTrue(player.gameMode.destroyBlock(target) && level.getBlockState(target).isAir(), "Mining failed");
        var mined = level.getEntitiesOfClass(ItemEntity.class, new AABB(target).inflate(1));
        test.assertTrue(mined.size() == 1 && ItemStack.matches(mined.getFirst().getItem(), expected), "One fired block recovered");
        test.assertTrue(SampleKnowledge.known(player).isEmpty(), "Clay never identifies a specimen");
        test.succeed();
    }

    @GameTest public void toolsAndDoubledSlabs(GameTestHelper test) {
        var pos = test.absolutePos(new BlockPos(2,2,2));
        for (var set : KaolinContent.SETS) {
            boolean raw = set.baseBlock == KaolinContent.KAOLIN;
            var tool = new ItemStack(raw ? Items.WOODEN_SHOVEL : Items.WOODEN_PICKAXE);
            for (Block block : List.<Block>of(set.baseBlock, set.slab, set.stairs, set.wall)) {
                var state = block.defaultBlockState();
                test.assertTrue(state.is(raw ? BlockTags.MINEABLE_WITH_SHOVEL : BlockTags.MINEABLE_WITH_PICKAXE)
                        && state.requiresCorrectToolForDrops() != raw && (raw || tool.isCorrectToolForDrops(state)), "Mining " + block);
                var drops = Block.getDrops(state, test.getLevel(), pos, null, null, tool);
                test.assertTrue(drops.size() == 1 && ItemStack.matches(drops.getFirst(), new ItemStack(block)), "Loot " + block);
            }
            var both = set.slab.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.DOUBLE);
            var loot = Block.getDrops(both, test.getLevel(), pos, null, null, tool);
            test.assertTrue(loot.size() == 1 && ItemStack.matches(loot.getFirst(), new ItemStack(set.slab, 2))
                    && both.is(BlockTags.SLABS) && set.stairs.defaultBlockState().is(BlockTags.STAIRS)
                    && set.wall.defaultBlockState().is(BlockTags.WALLS), set.base);
        }
        test.succeed();
    }
}
