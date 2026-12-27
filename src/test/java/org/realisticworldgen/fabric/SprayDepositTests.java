package org.realisticworldgen.fabric;

import java.lang.reflect.Proxy;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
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

    @Test void sprayChecksTheActualAirCellAtEachHeight() {
        var chunk=new ProtoChunk(new ChunkPos(-1,1),UpgradeData.EMPTY,LevelHeightAccessor.create(0,0),null,null);
        var level=(WorldGenLevel)Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class},(p,m,a)->{
                    assertEquals("getBlockState",m.getName());
                    var at=(BlockPos)a[0];
                    return (at.getY()==80?Blocks.GRAVEL:Blocks.AIR).defaultBlockState();
                });
        var surface=DecoDecoration.groundOf(level,chunk,List.of(
                new BoundingBox(-1,82,16,-1,84,16),new BoundingBox(-1,69,16,-1,72,16)));
        assertFalse(PlanetChunkGenerator.sprayAir(surface,-1,80,16));
        assertTrue(PlanetChunkGenerator.sprayAir(surface,-1,81,16));
        assertFalse(PlanetChunkGenerator.sprayAir(surface,-1,82,16));
        assertFalse(PlanetChunkGenerator.sprayAir(surface,-1,71,16));
        assertTrue(PlanetChunkGenerator.sprayAir(surface,-2,71,16));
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
