package org.realisticworldgen.fabric;

import java.lang.reflect.Proxy;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VillageSkinTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private BlockState floor,cover;
    private boolean denied,changed;
    private int writes;

    private void apply(BlockPos base,Block plant) {
        floor=Blocks.GRASS_BLOCK.defaultBlockState();
        cover=plant.defaultBlockState();
        writes=0;
        var above=base.above();
        var level=(WorldGenLevel)Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class},(proxy,method,args)->{
                    if(method.getName().equals("getBlockState")) {
                        assertEquals(above,args[0]);
                        return cover;
                    }
                    assertEquals("setBlock",method.getName());
                    writes++;
                    if(base.equals(args[0])) {
                        if(denied) return false;
                        floor=(BlockState)args[1];
                        if(changed) cover=Blocks.TORCH.defaultBlockState();
                    } else {
                        assertEquals(above,args[0]);
                        assertTrue(floor.is(Blocks.SAND));
                        cover=(BlockState)args[1];
                    }
                    return true;
                });
        SubBiomeDecoration.VillageMargin.skin(level,base,Blocks.SAND.defaultBlockState());
    }

    @Test void grassInAnOpenGapNoLongerPreservesAnIsolatedTurfBlock() {
        for(var pos:new BlockPos[]{new BlockPos(17254,64,10468),new BlockPos(17297,64,10450)}) {
            apply(pos,Blocks.SHORT_GRASS);
            assertTrue(floor.is(Blocks.SAND));
            assertTrue(cover.isAir());
            assertEquals(2,writes);
            apply(pos,Blocks.AIR);
            assertTrue(floor.is(Blocks.SAND));
            assertEquals(1,writes);
        }
    }

    @Test void otherCoverStillProtectsTheColumn() {
        for(var block:new Block[]{Blocks.TORCH,Blocks.CHEST,Blocks.WATER,Blocks.WHEAT,Blocks.DEAD_BUSH,
                Blocks.SHORT_DRY_GRASS,Blocks.TALL_GRASS,Blocks.POPPY}) {
            apply(BlockPos.ZERO,block);
            assertEquals(0,writes);
            assertTrue(cover.is(block));
        }
    }

    @Test void failedSkinOrChangedPlantDoesNotClearAnything() {
        denied=true;
        apply(BlockPos.ZERO,Blocks.SHORT_GRASS);
        assertTrue(floor.is(Blocks.GRASS_BLOCK));
        assertTrue(cover.is(Blocks.SHORT_GRASS));
        assertEquals(1,writes);
        denied=false;
        changed=true;
        apply(BlockPos.ZERO,Blocks.SHORT_GRASS);
        assertTrue(cover.is(Blocks.TORCH));
        assertEquals(1,writes);
    }
}
