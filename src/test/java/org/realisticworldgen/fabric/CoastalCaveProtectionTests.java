package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CoastalCaveProtectionTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void entrancesAndBlowholesMustRetainLootAndUnbreakableBlocks() {
        for(var block:List.of(Blocks.BARREL,Blocks.CHEST,Blocks.SPAWNER,Blocks.SUSPICIOUS_SAND,
                Blocks.SUSPICIOUS_GRAVEL,Blocks.BEDROCK,Blocks.BARRIER,Blocks.STRUCTURE_VOID)) {
            assertTrue(SeaCaveBlocks.protectedCell(block.defaultBlockState()),block.toString());
        }
    }

    @Test void fluidInABlockEntityDoesNotAuthorizeAStoneSeal() {
        for(var block:List.of(Blocks.CHEST,Blocks.OAK_SIGN)) {
            var wet=block.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true);
            assertFalse(wet.getFluidState().isEmpty());
            assertTrue(SeaCaveBlocks.protectedCell(wet));
        }
    }

    @Test void ordinaryObstructionsAndLeaksRemainRepairable() {
        for(var block:List.of(Blocks.AIR,Blocks.STONE,Blocks.GRAVEL,Blocks.WATER,Blocks.LAVA)) {
            assertFalse(SeaCaveBlocks.protectedCell(block.defaultBlockState()),block.toString());
        }
    }
}
