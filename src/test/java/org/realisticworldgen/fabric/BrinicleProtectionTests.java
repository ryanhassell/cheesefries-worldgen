package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BrinicleProtectionTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void brushableBlocksCannotBeFrozenOrConvertedToSediment() {
        for(var block:java.util.List.of(Blocks.SUSPICIOUS_SAND,Blocks.SUSPICIOUS_GRAVEL,Blocks.BARREL)) {
            var state=block.defaultBlockState();
            assertTrue(state.hasBlockEntity());
            assertFalse(DryColdDecoration.mayAlterGround(state));
            assertFalse(BrinicleBlock.bed(state));
            assertFalse(DryColdDecoration.GAME_KINDS.sand(state));
            assertFalse(DryColdDecoration.GAME_KINDS.rock(state));
        }
    }

    @Test void existingFluidCannotBeConvertedToGround() {
        var wet=Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true);
        assertFalse(DryColdDecoration.mayAlterGround(wet));
        assertFalse(BrinicleBlock.bed(wet));
        assertFalse(BrinicleBlock.bed(Blocks.WATER.defaultBlockState()));
    }

    @Test void ordinaryBedRemainsEligible() {
        for(var block:java.util.List.of(Blocks.GRAVEL,Blocks.CLAY,Blocks.MUD)) {
            assertTrue(DryColdDecoration.mayAlterGround(block.defaultBlockState()));
            assertTrue(BrinicleBlock.bed(block.defaultBlockState()));
        }
    }
}
