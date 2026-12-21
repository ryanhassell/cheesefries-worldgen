package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SprayDepositTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void spraySkipsBrushableBanksEvenWithASturdyDryTop() {
        var level=EmptyBlockGetter.INSTANCE;
        var pos=BlockPos.ZERO;
        for(var block:java.util.List.of(Blocks.SUSPICIOUS_GRAVEL,Blocks.SUSPICIOUS_SAND)) {
            var deposit=block.defaultBlockState();
            assertTrue(deposit.isFaceSturdy(level,pos,Direction.UP));
            assertTrue(deposit.getFluidState().isEmpty());
            assertFalse(PlanetChunkGenerator.sprayGround(deposit,level,pos));
        }
    }

    @Test void sprayStillAcceptsNormalBanksAndRejectsFluidsAndGaps() {
        var level=EmptyBlockGetter.INSTANCE;
        var pos=BlockPos.ZERO;
        assertTrue(PlanetChunkGenerator.sprayGround(Blocks.GRAVEL.defaultBlockState(),level,pos));
        assertTrue(PlanetChunkGenerator.sprayGround(Blocks.STONE.defaultBlockState(),level,pos));
        assertFalse(PlanetChunkGenerator.sprayGround(Blocks.WATER.defaultBlockState(),level,pos));
        assertFalse(PlanetChunkGenerator.sprayGround(Blocks.AIR.defaultBlockState(),level,pos));
    }
}
