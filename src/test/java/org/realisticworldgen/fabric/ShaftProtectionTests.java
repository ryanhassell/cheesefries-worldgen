package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ShaftProtectionTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void aChestBetweenAirCellsIsNeitherDebrisNorAThinRoof() {
        for(var block:List.of(Blocks.CHEST,Blocks.BARREL,Blocks.SPAWNER,Blocks.SUSPICIOUS_SAND,
                Blocks.SUSPICIOUS_GRAVEL,Blocks.BEDROCK,Blocks.STRUCTURE_VOID)) {
            var state=block.defaultBlockState();
            assertTrue(SolverBlocks.protectedCell(state),block.toString());
            assertFalse(SolverBlocks.thinRock(state),block.toString());
        }
    }

    @Test void aWaterloggedBlockEntityIsProtectedFromRimAndWallRepair() {
        for(var block:List.of(Blocks.CHEST,Blocks.OAK_SIGN)) {
            var wet=block.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true);
            assertFalse(wet.getFluidState().isEmpty());
            assertTrue(SolverBlocks.protectedCell(wet));
        }
    }

    @Test void ordinaryCaveRepairStillDistinguishesRockFromFluidsAndAir() {
        for(var block:List.of(Blocks.AIR,Blocks.WATER,Blocks.LAVA)) {
            assertFalse(SolverBlocks.protectedCell(block.defaultBlockState()));
            assertFalse(SolverBlocks.thinRock(block.defaultBlockState()));
        }
        assertTrue(SolverBlocks.thinRock(Blocks.STONE.defaultBlockState()));
        assertTrue(SolverBlocks.thinRock(Blocks.DEEPSLATE.defaultBlockState()));
    }
}
