package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BubbleColumnBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class PeridotiteLiftGameTests {
    @GameTest(maxTicks = 80)
    public void minedBaseLiftsSourceWaterUntilReplaced(GameTestHelper test) {
        var level = test.getLevel();
        var base = test.absolutePos(new BlockPos(2, 2, 3));
        var control = base.east(2);
        var rock = OphioliteContent.PERIDOTITE;
        var up = BlockTags.ENABLES_BUBBLE_COLUMN_PUSH_UP;
        test.assertTrue(WorldgenContent.SPRING_VENT.defaultBlockState().is(up)
                && Blocks.SOUL_SAND.defaultBlockState().is(up), "Existing lift sources missing");

        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        var approach = base.north(2).below();
        level.setBlockAndUpdate(approach.below(), Blocks.STONE.defaultBlockState());
        player.snapTo(Vec3.atBottomCenterOf(approach));
        level.setBlockAndUpdate(base, rock.defaultBlockState());
        var pick = new ItemStack(Items.IRON_PICKAXE);
        var drops = Block.getDrops(level.getBlockState(base), level, base, null, player, pick);
        test.assertTrue(pick.isCorrectToolForDrops(rock.defaultBlockState()) && drops.size() == 1
                && ItemStack.matches(drops.getFirst(), new ItemStack(rock)), "Expected one reusable lift base");
        level.setBlockAndUpdate(base, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(control, OphioliteContent.SERPENTINITE.defaultBlockState());
        for (var pos : new BlockPos[]{base, control}) {
            level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(pos.above(3), Blocks.GLASS.defaultBlockState());
            for (int y = 1; y <= 2; y++) {
                for (var side : Direction.Plane.HORIZONTAL)
                    level.setBlockAndUpdate(pos.above(y).relative(side), Blocks.GLASS.defaultBlockState());
                level.setBlockAndUpdate(pos.above(y), Blocks.WATER.defaultBlockState());
            }
        }

        player.setItemInHand(InteractionHand.MAIN_HAND, drops.getFirst());
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(base), Direction.UP, base.below(), false);
        player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
        test.assertTrue(level.getBlockState(base).is(rock) && player.getMainHandItem().isEmpty(), "Place one base");
        test.runAfterDelay(30, () -> {
            for (int y = 1; y <= 2; y++) {
                var state = level.getBlockState(base.above(y));
                test.assertTrue(state.is(Blocks.BUBBLE_COLUMN) && !state.getValue(BubbleColumnBlock.DRAG_DOWN),
                        "Missing upward column at height " + y);
                test.assertTrue(level.getBlockState(control.above(y)).is(Blocks.WATER), "Serpentinite activated");
            }
            level.setBlockAndUpdate(base, Blocks.STONE.defaultBlockState());
            test.runAfterDelay(20, () -> {
                for (int y = 1; y <= 2; y++) {
                    var state = level.getBlockState(base.above(y));
                    test.assertTrue(state.is(Blocks.WATER) && state.getFluidState().isSource(), "Lost source water");
                }
                test.succeed();
            });
        });
    }
}
