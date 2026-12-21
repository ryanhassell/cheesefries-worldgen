package org.realisticworldgen.fabric;

import java.lang.reflect.Proxy;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.SubBiomeDecoration.SpringWall;

class FinishedPoolBankTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static boolean holds(ChunkStatus status,int gap) {
        // Only the real chunk status is used. The bank lives in the region fixture.
        var chunk=new ProtoChunk(new ChunkPos(-1,1),UpgradeData.EMPTY,LevelHeightAccessor.create(0,0),null,null);
        chunk.setPersistedStatus(status);
        var region=(WorldGenLevel)Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class},(proxy,method,args)->{
                    if(method.getName().equals("getChunk")) {
                        assertArrayEquals(new Object[]{-1,1,ChunkStatus.EMPTY,false},args);
                        return chunk;
                    }
                    assertEquals("getBlockState",method.getName());
                    assertNotSame(ChunkStatus.TERRAIN,status);
                    var pos=(BlockPos)args[0];
                    assertEquals(-1,pos.getX());
                    assertEquals(16,pos.getZ());
                    assertTrue(pos.getY()==65||pos.getY()==66);
                    return (pos.getY()==gap?Blocks.AIR:Blocks.CALCITE).defaultBlockState();
                });
        return SpringWall.bank(region,-1,16,64,66);
    }

    @Test void aFinishedChunkCannotPromiseMissingPartsOfTheBank() {
        for(var status:new ChunkStatus[]{ChunkStatus.FEATURES,ChunkStatus.LIGHT,ChunkStatus.FULL}) {
            assertFalse(holds(status,65));
            assertFalse(holds(status,66));
            assertTrue(holds(status,64));
        }
    }

    @Test void undecoratedGroundStillUsesThePlannedBank() {
        assertTrue(holds(ChunkStatus.TERRAIN,65));
    }

    @Test void noChunkFetchForMissingOrSameChunkBanks() {
        var level=(WorldGenLevel)Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class},(proxy,method,args)->{
                    assertEquals("hasChunk",method.getName());
                    assertArrayEquals(new Object[]{-1,1},args);
                    return false;
                });
        assertFalse(SpringWall.available(level,0,16,-1,16,64,66));
        assertTrue(SpringWall.available(level,0,16,1,16,64,66));
    }
}
