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
import org.realisticworldgen.planet.Sabkhas.Feature;

import static org.junit.jupiter.api.Assertions.*;

class SabkhaCoverTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final BlockPos ABOVE=new BlockPos(17280,65,10463);
    private BlockState cover;
    private int writes;
    private boolean denied;

    private WorldGenLevel column(Block floor,Block plant) {
        cover=plant.defaultBlockState();
        writes=0;
        return (WorldGenLevel)Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class},(proxy,method,args)->{
                    var pos=(BlockPos)args[0];
                    if(method.getName().equals("getBlockState")) {
                        if(pos.equals(ABOVE.below()))return floor.defaultBlockState();
                        assertEquals(ABOVE,pos);
                        return cover;
                    }
                    assertEquals("setBlock",method.getName());
                    assertEquals(ABOVE,pos);
                    assertTrue(((BlockState)args[1]).isAir());
                    writes++;
                    if(denied)return false;
                    cover=(BlockState)args[1];
                    return true;
                });
    }

    private void finish(WorldGenLevel level,BlockState original,Feature feature) {
        SubBiomeDecoration.SurfacePlants.sabkha(level,ABOVE,original,feature);
    }

    @Test void shellLineDoesNotLeaveAnUnsupportedBush() {
        var level=column(Blocks.CALCITE,Blocks.DEAD_BUSH);
        assertFalse(cover.canSurvive(level,ABOVE));
        finish(level,cover,Feature.SHELLS);
        assertTrue(cover.isAir());
        assertEquals(1,writes);
    }

    @Test void compactedGroundIsCheckedSeparatelyFromMud() {
        var level=column(Blocks.PACKED_MUD,Blocks.DEAD_BUSH);
        assertFalse(cover.canSurvive(level,ABOVE));
        finish(level,cover,Feature.NONE);
        assertTrue(cover.isAir());
    }

    @Test void dryCoverOnPlainFlatsFollowsActualSurvival() {
        for(var floor:new Block[]{Blocks.SAND,Blocks.MUD,Blocks.PACKED_MUD})
            for(var plant:new Block[]{Blocks.DEAD_BUSH,Blocks.SHORT_DRY_GRASS,Blocks.TALL_DRY_GRASS}) {
                var level=column(floor,plant);
                boolean supported=cover.canSurvive(level,ABOVE);
                finish(level,cover,Feature.NONE);
                assertEquals(supported,cover.is(plant),floor+" / "+plant);
                assertEquals(supported?0:1,writes);
            }
    }

    @Test void grassStillYieldsToDunesAndCracks() {
        for(var feature:new Feature[]{Feature.DUNE,Feature.CRACK}) {
            var level=column(Blocks.SAND,Blocks.SHORT_DRY_GRASS);
            finish(level,cover,feature);
            assertTrue(cover.isAir());
        }
    }

    @Test void doNotRemoveChangedCoverOrRetryDeniedWrites() {
        var level=column(Blocks.CALCITE,Blocks.CHEST);
        finish(level,Blocks.DEAD_BUSH.defaultBlockState(),Feature.SHELLS);
        assertEquals(0,writes);
        assertTrue(cover.is(Blocks.CHEST));
        denied=true;
        level=column(Blocks.CALCITE,Blocks.DEAD_BUSH);
        finish(level,cover,Feature.SHELLS);
        assertEquals(1,writes);
        assertTrue(cover.is(Blocks.DEAD_BUSH));
    }
}
