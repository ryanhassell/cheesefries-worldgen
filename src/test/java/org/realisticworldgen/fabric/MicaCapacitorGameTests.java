package org.realisticworldgen.fabric;

import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING;
import static net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT;
import static net.minecraft.world.level.block.state.properties.BlockStateProperties.POWER;

public final class MicaCapacitorGameTests {
    @GameTest public void separateSheetCraftAndRecoverDevice(GameTestHelper test) {
        var level = test.getLevel();
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        var rock = GreisenContent.GREISEN.defaultBlockState();
        level.setBlockAndUpdate(pos, rock);
        var pick = new ItemStack(Items.IRON_PICKAXE);
        var silk = pick.copy();
        var fortune = pick.copy();
        var enchantments = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        silk.enchant(enchantments.getOrThrow(Enchantments.SILK_TOUCH), 1);
        fortune.enchant(enchantments.getOrThrow(Enchantments.FORTUNE), 3);
        var intact = Block.getDrops(rock, level, pos, null, player, silk);
        var flakes = Block.getDrops(rock, level, pos, null, player, fortune);
        test.assertTrue(pick.isCorrectToolForDrops(rock) && intact.size() == 1
                && ItemStack.matches(intact.getFirst(), new ItemStack(GreisenContent.GREISEN)), "Keep greisen");
        test.assertTrue(flakes.size() == 1 && ItemStack.matches(flakes.getFirst(), new ItemStack(GreisenContent.MICA_FLAKE)),
                "Fortune III must split one sheet and consume the rock");

        var tin = new ItemStack(NewOreItems.TIN_INGOT);
        var dust = new ItemStack(Items.REDSTONE);
        var stone = new ItemStack(Items.STONE);
        var grid = CraftingInput.of(3, 3, List.of(tin, flakes.getFirst(), tin.copy(), dust, ItemStack.EMPTY,
                dust.copy(), stone, stone.copy(), stone.copy()));
        var recipe = level.getServer().getRecipeManager().getRecipeFor(RecipeType.CRAFTING, grid, level).orElseThrow();
        var result = recipe.value().assemble(grid);
        var block = GreisenContent.CAPACITOR;
        test.assertTrue(ItemStack.matches(result, new ItemStack(block)), "Craft one capacitor");
        var state = block.defaultBlockState().setValue(POWER, 7);
        level.setBlockAndUpdate(pos, state);
        var recovered = Block.getDrops(state, level, pos, null, player, pick);
        test.assertTrue(pick.isCorrectToolForDrops(state) && recovered.size() == 1
                && ItemStack.matches(recovered.getFirst(), result), "Recover the device without stored power");
        test.succeed();
    }

    @GameTest(maxTicks = 60)
    public void chargedPistonLandingPowersThroughStone(GameTestHelper test) {
        var level = test.getLevel();
        var target = test.absolutePos(new BlockPos(3, 2, 3));
        var start = target.west();
        var piston = start.west();
        var lamp = target.north(2);
        var source = Blocks.REDSTONE_BLOCK.defaultBlockState();
        var capacitor = GreisenContent.CAPACITOR;
        level.setBlockAndUpdate(target.north(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(lamp, Blocks.REDSTONE_LAMP.defaultBlockState());
        level.setBlockAndUpdate(start.south(), source);
        level.setBlockAndUpdate(target.south(), source);
        level.setBlockAndUpdate(start, capacitor.defaultBlockState());
        level.setBlockAndUpdate(piston, Blocks.PISTON.defaultBlockState().setValue(FACING, Direction.EAST));
        test.assertTrue(level.getSignal(start, Direction.SOUTH) == 15 && !level.hasNeighborSignal(lamp)
                && !level.getBlockState(lamp).getValue(LIT), "Charged at origin, destination circuit dark");

        // Push sideways onto an already powered input. No change in stored power will wake the lamp.
        level.setBlockAndUpdate(piston.below(), source);
        test.runAfterDelay(10, () -> {
            test.assertTrue(level.getBlockState(target).is(capacitor) && level.getSignal(target, Direction.SOUTH) == 15
                    && level.hasNeighborSignal(lamp), "Moved capacitor must strongly power the stone");
            test.assertTrue(level.getBlockState(lamp).getValue(LIT), "Landing must light the lamp beyond the stone");
            level.setBlockAndUpdate(target.south(), Blocks.AIR.defaultBlockState());
        });
        test.runAfterDelay(48, () -> {
            test.assertTrue(level.getBlockState(target).is(capacitor) && level.getSignal(target, Direction.SOUTH) == 0
                    && !level.getBlockState(lamp).getValue(LIT), "Lamp must go out after discharge");
            test.succeed();
        });
    }

    @GameTest(maxTicks = 150)
    public void rearPulseFadesOnFrontDustAtAllThreeRates(GameTestHelper test) {
        var level = test.getLevel();
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        for (int i = 0; i < 3; i++) {
            var p = test.absolutePos(new BlockPos(1 + 2 * i, 2, 3));
            level.setBlockAndUpdate(p.north().below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(p, GreisenContent.CAPACITOR.defaultBlockState());
            var hit = new BlockHitResult(Vec3.atCenterOf(p), Direction.UP, p, false);
            for (int click = 0; click < i; click++) level.getBlockState(p).useWithoutItem(level, player, hit);
            test.assertTrue(level.getBlockState(p).getValue(MicaCapacitorBlock.RATE) == i + 1, "Select rate");
            level.setBlockAndUpdate(p.north(), Blocks.REDSTONE_WIRE.defaultBlockState());
            level.setBlockAndUpdate(p.south(), Blocks.REDSTONE_BLOCK.defaultBlockState());
            int interval = 2 << i;
            test.runAfterDelay(4, () -> {
                test.assertTrue(level.getSignal(p, Direction.SOUTH) == 15 && level.getSignal(p, Direction.WEST) == 0,
                        "Only front charged");
                level.setBlockAndUpdate(p.south(), Blocks.AIR.defaultBlockState());
            });
            for (int step = 0; step <= 15; step++) {
                int expected = 15 - step;
                test.runAfterDelay(5 + step * interval, () -> {
                    var wire = level.getBlockState(p.north());
                    test.assertTrue(level.getSignal(p, Direction.SOUTH) == expected && wire.is(Blocks.REDSTONE_WIRE)
                            && wire.getValue(POWER) == expected, "Expected " + expected + " at interval " + interval);
                });
            }
        }
        test.runAfterDelay(130, test::succeed);
    }
}
