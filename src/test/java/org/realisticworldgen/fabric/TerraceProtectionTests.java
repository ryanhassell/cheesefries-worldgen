package org.realisticworldgen.fabric;

import java.lang.reflect.Proxy;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TerraceProtectionTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** The first block across a chunk seam. No neighbouring reads, writes or chunk fetches. */
    private static boolean open(int ground,int top,int depth,int obstacleY,Block obstacle) {
        var level=(WorldGenLevel)Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class},(proxy,method,args)->{
                    assertEquals("getBlockState",method.getName());
                    var pos=(BlockPos)args[0];
                    assertEquals(16,pos.getX());
                    assertEquals(-1,pos.getZ());
                    assertTrue(pos.getY()>=Math.min(ground,top-depth)&&pos.getY()<=top);
                    return (pos.getY()==obstacleY?obstacle:pos.getY()>ground?Blocks.AIR:Blocks.GRAVEL).defaultBlockState();
                });
        return SubBiomeDecoration.TerraceBlocks.open(level,16,-1,ground,top,depth);
    }

    @Test void aRaisedBankCannotPromiseToReplaceAnInventory() {
        for(int y=64;y<=66;y++) {
            assertFalse(open(64,66,0,y,Blocks.CHEST));
            assertFalse(open(64,66,0,y,Blocks.BARREL));
        }
        assertTrue(open(64,66,0,67,Blocks.CHEST));
    }

    @Test void deepPoolChecksTheBedEvenBelowModelGround() {
        assertFalse(open(66,66,2,64,Blocks.CHEST));
        assertFalse(open(65,66,2,64,Blocks.CHEST));
        assertTrue(open(66,66,1,64,Blocks.CHEST));
        assertTrue(open(65,66,0,64,Blocks.CHEST));
    }

    @Test void avoidUnbreakableBlocksMarkersAndForeignFluids() {
        for(var block:new Block[]{Blocks.BEDROCK,Blocks.STRUCTURE_VOID,Blocks.LAVA,Blocks.SPAWNER})
            assertFalse(open(64,66,0,65,block),block.toString());
    }

    @Test void naturalAndCompletedColumnsRemainAvailableInEitherOrder() {
        for(var block:new Block[]{Blocks.AIR,Blocks.SHORT_DRY_GRASS,Blocks.GRAVEL,Blocks.CALCITE,Blocks.WATER})
            assertTrue(open(64,66,0,65,block),block.toString());
    }
}
