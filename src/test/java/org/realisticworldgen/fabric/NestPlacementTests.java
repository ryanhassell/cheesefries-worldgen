package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NestPlacementTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void protectedAndWetCellsAreNeverNestOrSnagSpace() {
        for(var block:java.util.List.of(Blocks.LIGHT,Blocks.STRUCTURE_VOID,Blocks.CHEST,
                Blocks.WATER,Blocks.LAVA,Blocks.SEAGRASS,Blocks.STONE)) {
            var state=block.defaultBlockState();
            assertFalse(NestPlacement.open(EmptyBlockGetter.INSTANCE,BlockPos.ZERO,state,false),state::toString);
            assertFalse(NestPlacement.open(EmptyBlockGetter.INSTANCE,BlockPos.ZERO,state,true),state::toString);
        }
    }

    @Test void dryPlantsAndSnowStillLeaveRoom() {
        for(var block:java.util.List.of(Blocks.AIR,Blocks.SHORT_GRASS,Blocks.SNOW)) {
            var state=block.defaultBlockState();
            assertTrue(NestPlacement.open(EmptyBlockGetter.INSTANCE,BlockPos.ZERO,state,false),state::toString);
            assertTrue(NestPlacement.open(EmptyBlockGetter.INSTANCE,BlockPos.ZERO,state,true),state::toString);
        }
    }

    @Test void persistentLeavesAndBlockEntitiesAreProtected() {
        var leaves=Blocks.OAK_LEAVES.defaultBlockState();
        assertFalse(NestPlacement.protectedBlock(leaves));
        assertTrue(NestPlacement.protectedBlock(leaves.setValue(BlockStateProperties.PERSISTENT,true)));
        assertTrue(NestPlacement.protectedBlock(Blocks.BARREL.defaultBlockState()));
    }
}
