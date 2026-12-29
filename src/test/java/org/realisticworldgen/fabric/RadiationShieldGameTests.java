package org.realisticworldgen.fabric;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.NbtOps;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.properties.StairsShape;
import net.minecraft.world.phys.Vec3;
import org.realisticworldgen.fabric.ageing.AgeShape;
import org.realisticworldgen.fabric.ageing.AgeingMetals;
import org.realisticworldgen.fabric.ageing.AgeingRegistry;

public final class RadiationShieldGameTests {
    @GameTest public void onlyCrossedLeadCounts(GameTestHelper test) {
        var level = test.getLevel();
        var middle = test.absolutePos(new BlockPos(3, 2, 3));
        var lead = AgeingRegistry.sets().stream().filter(set -> set.metal() == AgeingMetals.LEAD)
                .findFirst().orElseThrow().entries();
        RadiationShield.Loaded loaded = level.getChunkSource()::getChunkNow;
        var low = Vec3.atBottomCenterOf(middle.west(2)).add(0, .25, 0);
        var high = low.add(0, .5, 0);
        test.assertTrue(lead.size() == 24, "All lead stages, shapes and wax finishes");
        level.setBlockAndUpdate(middle, Blocks.STONE.defaultBlockState());
        test.assertTrue(RadiationShield.transmission(low, low.add(4, 0, 0), loaded) == 1, "Ordinary stone");
        for (var entry : lead) {
            var state = entry.block().defaultBlockState();
            for (var variant : entry.block().getStateDefinition().getPossibleStates()) {
                var saved = BlockState.CODEC.encodeStart(NbtOps.INSTANCE, variant).getOrThrow();
                test.assertTrue(BlockState.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow() == variant, "Restore " + variant);
            }
            level.setBlockAndUpdate(middle, state);
            test.assertTrue(RadiationShield.transmission(low, low.add(4, 0, 0), loaded) == .5, entry.name());
            if (entry.shape() == AgeShape.SLAB) {
                test.assertTrue(RadiationShield.transmission(high, high.add(4, 0, 0), loaded) == 1, "Slab gap");
                var edge = low.add(0, .25, 0);
                test.assertTrue(RadiationShield.transmission(edge, edge.add(4, 0, 0), loaded) == 1, "Flush slab surface");
                level.setBlockAndUpdate(middle, state.setValue(SlabBlock.TYPE, SlabType.TOP));
                test.assertTrue(RadiationShield.transmission(edge, edge.add(4, 0, 0), loaded) == 1, "Flush slab underside");
                level.setBlockAndUpdate(middle, state.setValue(SlabBlock.TYPE, SlabType.DOUBLE));
                test.assertTrue(RadiationShield.transmission(high, high.add(4, 0, 0), loaded) == .5, "Double slab once");
            }
            if (entry.shape() == AgeShape.STAIRS) {
                var straight = state.setValue(StairBlock.FACING, Direction.NORTH)
                        .setValue(StairBlock.SHAPE, StairsShape.STRAIGHT);
                for (Half half : Half.values()) {
                    level.setBlockAndUpdate(middle, straight.setValue(StairBlock.HALF, half));
                    var tread = low.add(0, .25, .25);
                    var riser = low.add(0, .25, -.25);
                    test.assertTrue(RadiationShield.transmission(tread, tread.add(4, 0, 0), loaded) == 1, "Tread");
                    test.assertTrue(RadiationShield.transmission(riser, riser.add(4, 0, 0), loaded) == .5, "Riser");
                }
            }
        }
        var full = lead.stream().filter(e -> e.shape().full()).findFirst().orElseThrow().block().defaultBlockState();
        level.setBlockAndUpdate(middle, full);
        level.setBlockAndUpdate(middle.east(), full);
        test.assertTrue(RadiationShield.transmission(low, low.add(4, 0, 0), loaded) == .25, "Two blocks");
        test.succeed();
    }
}
