package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

public final class UraniniteGlassGameTests {
    @GameTest(maxTicks = 250)
    public void oneSilkOreSwitchesOnlyTheGlassOnItsFace(GameTestHelper test) {
        var level = test.getLevel();
        var glass = test.absolutePos(new BlockPos(3, 2, 3));
        var pane = glass.east();
        var ore = HostOreContent.modBlock("realistic_worldgen:granite_uranium_ore");
        var coffinite = HostOreContent.modBlock("realistic_worldgen:sandstone_uranium_ore");
        var carnotite = HostOreContent.modBlock("realistic_worldgen:red_sandstone_uranium_ore");
        var stone = Blocks.STONE.defaultBlockState();
        // Shield both windows from sky without changing the time or weather.
        for (var p : BlockPos.betweenClosed(glass.offset(-1, -1, -1), pane.offset(1, 1, 1))) {
            level.setBlockAndUpdate(p.immutable(), stone);
        }
        level.setBlockAndUpdate(glass, UraniumGlassContent.GLASS.defaultBlockState());
        level.setBlockAndUpdate(pane, UraniumGlassContent.PANE.defaultBlockState());
        for (var d : Direction.values()) {
            var p = glass.relative(d);
            var old = level.getBlockState(p);
            level.setBlockAndUpdate(p, ore.defaultBlockState());
            test.assertTrue(UraniumGlassContent.touchesPitchblende(level, glass), "Missed face " + d);
            level.setBlockAndUpdate(p, old);
        }

        var player = test.makeMockPlayer(GameType.SURVIVAL);
        var pick = new ItemStack(Items.IRON_PICKAXE);
        pick.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH), 1);
        level.setBlockAndUpdate(glass.below(), ore.defaultBlockState());
        level.setBlockAndUpdate(pane.below(), coffinite.defaultBlockState());
        var wait = UraniumGlassContent.UPDATE_TICKS + 4;
        test.runAfterDelay(wait, () -> {
            check(test, glass, UraniumGlassContent.GLASS, true);
            check(test, pane, UraniumGlassContent.PANE, false);
            var state = level.getBlockState(glass.below());
            var drops = Block.getDrops(state, level, glass.below(), null, player, pick);
            test.assertTrue(pick.isCorrectToolForDrops(state) && drops.size() == 1
                    && ItemStack.matches(drops.getFirst(), new ItemStack(ore)), "Silk must return one reusable contact");
            level.setBlockAndUpdate(glass.below(), carnotite.defaultBlockState());
            level.setBlockAndUpdate(pane.below(), ore.defaultBlockState());
            test.runAfterDelay(wait, () -> {
                check(test, glass, UraniumGlassContent.GLASS, false);
                check(test, pane, UraniumGlassContent.PANE, true);
                test.succeed();
            });
        });
    }

    private static void check(GameTestHelper test, BlockPos pos, Block block, boolean on) {
        var level = test.getLevel();
        var state = level.getBlockState(pos);
        test.assertTrue(level.getBrightness(LightLayer.SKY, pos) < UraniumGlassRules.SKY_LIGHT_MIN, "Sky leak");
        test.assertTrue(state.is(block) && state.getValue(UraniumGlassContent.FLUORESCING) == on
                && state.emissiveRendering() == on && state.getLightEmission() == 0, "Wrong window state " + state);
    }
}
