package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.LAYERS;
import static net.minecraft.world.level.block.state.properties.BlockStateProperties.SNOWY;

/** Run with Fabric GameTest so the real spreading block, snow tag and survival mixin are all active. */
public final class SnowGrassTest {
    private static void tickUnder(GameTestHelper test, BlockState cover, Block base, Block expected) {
        var level = test.getLevel();
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(pos, base.defaultBlockState());
        level.setBlockAndUpdate(pos.above(), cover);
        test.assertTrue(level.getBlockState(pos.above()).equals(cover), "Missing cover " + cover);
        for (int i = 0; i < 5; i++) {
            level.getBlockState(pos).randomTick(level, pos, level.getRandom());
            var result = level.getBlockState(pos);
            test.assertTrue(result.is(expected), "Under " + cover + " got " + result + ", expected " + expected);
            if (expected == Blocks.GRASS_BLOCK) test.assertTrue(result.getValue(SNOWY), "Missing snow flag");
        }
        level.removeBlock(pos.above(), false);
        test.assertTrue(level.getBlockState(pos).equals(expected.defaultBlockState()), "Unexpected state after thaw");
    }

    @GameTest public void naturalSnow(GameTestHelper test) {
        for (int n = 1; n <= 8; n++)
            tickUnder(test, WorldgenContent.SURFACE_SNOW.defaultBlockState().setValue(LAYERS, n),
                    Blocks.GRASS_BLOCK, Blocks.GRASS_BLOCK);
        test.succeed();
    }

    @GameTest public void powder(GameTestHelper test) {
        for (int n = 1; n <= 8; n++)
            tickUnder(test, WorldgenContent.POWDER_SNOW_LAYER.defaultBlockState().setValue(LAYERS, n),
                    Blocks.GRASS_BLOCK, Blocks.GRASS_BLOCK);
        test.succeed();
    }

    @GameTest public void vegetation(GameTestHelper test) {
        for (var kind : SnowloggedVegetationBlock.Kind.values()) {
            for (int n = 1; n <= 8; n++) {
                var cover = WorldgenContent.SNOWLOGGED_VEGETATION.coveredState(Blocks.SHORT_GRASS.defaultBlockState(), kind, n);
                tickUnder(test, cover, Blocks.GRASS_BLOCK, Blocks.GRASS_BLOCK);
            }
        }
        test.succeed();
    }

    @GameTest public void vanillaAndDirt(GameTestHelper test) {
        var snow = Blocks.SNOW.defaultBlockState();
        tickUnder(test, snow, Blocks.GRASS_BLOCK, Blocks.GRASS_BLOCK);
        tickUnder(test, snow.setValue(LAYERS, 8), Blocks.GRASS_BLOCK, Blocks.DIRT);
        for (var block : new Block[]{Blocks.STONE, Blocks.SNOW_BLOCK, Blocks.WATER})
            tickUnder(test, block.defaultBlockState(), Blocks.GRASS_BLOCK, Blocks.DIRT);
        var seasonal = WorldgenContent.SURFACE_SNOW.defaultBlockState();
        tickUnder(test, seasonal, Blocks.DIRT, Blocks.DIRT);
        tickUnder(test, seasonal.setValue(LAYERS, 8), Blocks.MYCELIUM, Blocks.DIRT);
        test.succeed();
    }

    @GameTest public void recovery(GameTestHelper test) {
        var level = test.getLevel();
        var pos = test.absolutePos(new BlockPos(3, 2, 3));
        var snow = WorldgenContent.SURFACE_SNOW.defaultBlockState();
        level.setBlockAndUpdate(pos, Blocks.GRASS_BLOCK.defaultBlockState());
        level.setBlockAndUpdate(pos.above(), snow);
        level.setBlockAndUpdate(pos.above(2), Blocks.GLOWSTONE.defaultBlockState());
        level.setBlockAndUpdate(pos.east(), Blocks.DIRT.defaultBlockState());
        level.setBlockAndUpdate(pos.east().above(), snow);
        level.setBlockAndUpdate(pos.west(), Blocks.DIRT.defaultBlockState());
        level.setBlockAndUpdate(pos.west().above(), snow.setValue(LAYERS, 2));
        test.runAfterDelay(10, () -> {
            test.assertTrue(level.getMaxLocalRawBrightness(pos.above()) >= 9, "Need lit snow");
            var rng = RandomSource.create(42L);
            for (int i = 0; i < 128; i++) level.getBlockState(pos).randomTick(level, pos, rng);
            var grown = level.getBlockState(pos.east());
            test.assertTrue(grown.is(Blocks.GRASS_BLOCK) && grown.getValue(SNOWY), "No spread under thin snow");
            test.assertTrue(level.getBlockState(pos.west()).is(Blocks.DIRT), "Spread to buried dirt");
            test.succeed();
        });
    }
}
