package org.realisticworldgen.fabric;

import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.*;

public final class FuseCordGameTests {
    private static final InteractionHand HAND = InteractionHand.MAIN_HAND;

    private static ServerPlayer actor(GameTestHelper test, BlockPos at) {
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.snapTo(Vec3.atBottomCenterOf(at));
        player.getInventory().clearContent();
        return player;
    }

    @GameTest public void privateRecipeAndExactInputs(GameTestHelper test) {
        var table = test.absolutePos(new BlockPos(3, 2, 3));
        var level = test.getLevel();
        level.setBlockAndUpdate(table, Blocks.CRAFTING_TABLE.defaultBlockState());
        var crafter = actor(test, table.above());
        var other = actor(test, table.west());
        crafter.openMenu(level.getBlockState(table).getMenuProvider(level, table));
        var menu = (CraftingMenu) crafter.containerMenu;
        int slot = 1;
        for (var item : List.of(NewOreItems.SALTPETER, Items.STRING, Items.REDSTONE, Items.STRING)) {
            menu.setCarried(new ItemStack(item));
            menu.clicked(slot++, 0, ContainerInput.PICKUP, crafter);
        }
        var result = new ItemStack(WorldgenContent.FUSE_CORD, 4);
        FuseCordBlock.unlock(crafter);
        test.assertTrue(ItemStack.matches(menu.getSlot(0).getItem(), result)
                && SampleKnowledge.unknown(crafter, menu.getSlot(1).getItem())
                && !crafter.getRecipeBook().contains(FuseCordBlock.RECIPE), "Preview disclosed saltpeter");
        menu.clicked(0, 0, ContainerInput.PICKUP, crafter);
        test.assertTrue(ItemStack.matches(menu.getCarried(), result)
                && menu.getInputGridSlots().stream().noneMatch(s -> s.hasItem())
                && SampleKnowledge.known(crafter).equals(Set.of("saltpeter")), "Take four after spending four inputs");
        crafter.closeContainer();
        var recipe = level.getServer().getRecipeManager().byKey(FuseCordBlock.RECIPE).orElseThrow();
        crafter.resetRecipes(List.of(recipe));
        FuseCordBlock.unlock(crafter);
        FuseCordBlock.unlock(other);
        test.assertTrue(crafter.getRecipeBook().contains(FuseCordBlock.RECIPE)
                && !other.getRecipeBook().contains(FuseCordBlock.RECIPE)
                && SampleKnowledge.known(other).isEmpty(), "Join catch-up must respect personal knowledge");
        test.succeed();
    }

    private static void place(GameTestHelper test, ServerPlayer player, BlockPos pos) {
        var level = test.getLevel();
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        var stack = new ItemStack(WorldgenContent.FUSE_CORD);
        player.setItemInHand(HAND, stack);
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
        test.assertTrue(stack.useOn(new UseOnContext(player, HAND, hit)).consumesAction()
                && stack.isEmpty() && level.getBlockState(pos).is(WorldgenContent.FUSE_CORD), "Place one cord");
    }

    private static void light(GameTestHelper test, ServerPlayer player, BlockPos pos) {
        var level = test.getLevel();
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos).add(0, 0.0625, 0), Direction.UP, pos, false);
        var tool = new ItemStack(Items.FLINT_AND_STEEL);
        player.setItemInHand(HAND, tool);
        test.assertTrue(player.gameMode.useItemOn(player, level, tool, HAND, hit).consumesAction()
                && level.getBlockState(pos).getValue(LIT) && tool.getDamageValue() == 1, "Manual ignition costs one use");
        player.gameMode.useItemOn(player, level, tool, HAND, hit);
        test.assertTrue(tool.getDamageValue() == 1 && level.getBlockState(pos.above()).isAir(), "No double spend or fire");
    }

    @GameTest(maxTicks = 50) public void pulseTurnsSplitsAndStops(GameTestHelper test) {
        var level = test.getLevel();
        var junction = test.absolutePos(new BlockPos(3, 2, 3));
        var start = junction.west();
        var lamp = junction.south().east();
        var isolated = junction.east(2);
        var player = actor(test, junction.above());
        for (var pos : List.of(start, junction, junction.north(), junction.south(), isolated)) place(test, player, pos);
        level.setBlockAndUpdate(lamp, Blocks.REDSTONE_LAMP.defaultBlockState());
        level.setBlockAndUpdate(isolated.east(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        var idle = level.getBlockState(start);
        test.assertTrue(idle.getValue(EAST) && level.getBlockState(junction).getValue(WEST), "Both ends join");
        var drops = Block.getDrops(idle, level, start, null, player, ItemStack.EMPTY);
        test.assertTrue(drops.size() == 1 && ItemStack.matches(drops.getFirst(), new ItemStack(WorldgenContent.FUSE_CORD)),
                "Idle cord is recoverable");
        light(test, player, start);
        test.assertTrue(Block.getDrops(level.getBlockState(start), level, start, null, player, ItemStack.EMPTY).isEmpty()
                && !level.getBlockState(junction).getValue(LIT), "Spent cord has no loot and no immediate cascade");
        test.runAfterDelay(10, () -> test.assertTrue(level.getBlockState(start).isAir()
                && level.getSignal(junction, Direction.EAST) == 15 && !level.getBlockState(lamp).getValue(LIT), "One step"));
        test.runAfterDelay(18, () -> test.assertTrue(level.getBlockState(junction).isAir()
                && level.getBlockState(junction.north()).getValue(LIT)
                && level.getBlockState(junction.south()).getValue(LIT)
                && level.getBlockState(lamp).getValue(LIT), "Both branches and vanilla lamp"));
        test.runAfterDelay(32, () -> {
            test.assertTrue(level.getBlockState(junction.north()).isAir() && level.getBlockState(junction.south()).isAir()
                    && !level.getBlockState(lamp).getValue(LIT) && !level.getBlockState(isolated).getValue(LIT),
                    "No lingering pulse, gap jump or ignition from power");
            test.succeed();
        });
    }

    @GameTest(maxTicks = 30) public void replacedAndUnsupportedPiecesCannotCarryAnOldPulse(GameTestHelper test) {
        var level = test.getLevel();
        var start = test.absolutePos(new BlockPos(3, 2, 3));
        var player = actor(test, start.above());
        place(test, player, start);
        place(test, player, start.east());
        place(test, player, start.west());
        light(test, player, start);
        level.removeBlock(start, false);
        place(test, player, start);
        level.removeBlock(start.west().below(), false);
        test.runAfterDelay(12, () -> {
            test.assertTrue(level.getBlockState(start.west()).isAir() && !level.getBlockState(start).getValue(WEST)
                    && !level.getBlockState(start).getValue(LIT) && !level.getBlockState(start.east()).getValue(LIT),
                    "Support loss severs the arm and replaced cord ignores old ticks");
            test.succeed();
        });
    }
}
