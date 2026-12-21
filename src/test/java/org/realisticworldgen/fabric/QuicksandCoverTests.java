package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class QuicksandCoverTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void submergedPlantsKeepTheirSupportingBed() {
        for(var plant:List.of(Blocks.SEAGRASS,Blocks.TALL_SEAGRASS,Blocks.KELP,Blocks.KELP_PLANT,Blocks.SEA_PICKLE)) {
            var state=plant.defaultBlockState();
            assertFalse(state.getFluidState().isEmpty());
            assertFalse(SubBiomeDecoration.SurfacePlants.quicksandCover(state),plant.toString());
        }
    }

    @Test void standingCoversThatCleanupLeavesAloneKeepTheirSoil() {
        for(var block:List.of(Blocks.SUGAR_CANE,Blocks.CACTUS,Blocks.DEAD_BUSH,Blocks.CHEST))
            assertFalse(SubBiomeDecoration.SurfacePlants.quicksandCover(block.defaultBlockState()),block.toString());
    }

    @Test void openBankShallowWaterAndRemovableCoverRemainEligible() {
        for(var block:List.of(Blocks.AIR,Blocks.WATER,Blocks.SHORT_DRY_GRASS,Blocks.TALL_GRASS,Blocks.SNOW,Blocks.DANDELION))
            assertTrue(SubBiomeDecoration.SurfacePlants.quicksandCover(block.defaultBlockState()),block.toString());
    }
}
