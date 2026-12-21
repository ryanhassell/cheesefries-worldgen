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

class SpringDryCoverTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final BlockPos ABOVE=new BlockPos(15,103,8);
    private final Block[] dry={Blocks.DEAD_BUSH,Blocks.SHORT_DRY_GRASS,Blocks.TALL_DRY_GRASS};
    private BlockState cover;
    private int writes;

    private WorldGenLevel column(Block floor,Block plant) {
        cover=plant.defaultBlockState();
        writes=0;
        return (WorldGenLevel)Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class},(proxy,method,args)->{
                    var pos=(BlockPos)args[0];
                    if(method.getName().equals("getBlockState")) {
                        if(pos.equals(ABOVE.below())) return floor.defaultBlockState();
                        assertEquals(ABOVE,pos);
                        return cover;
                    }
                    assertEquals("setBlock",method.getName());
                    assertEquals(ABOVE,pos);
                    assertEquals(2,args[2]);
                    assertSame(Blocks.AIR.defaultBlockState(),args[1]);
                    writes++;
                    cover=(BlockState)args[1];
                    return true;
                });
    }

    @Test void dryPlantsCannotStandOnNewSpringWaterOrMineralLips() {
        for(var floor:new Block[]{Blocks.WATER,Blocks.CALCITE}) for(var plant:dry) {
            var level=column(floor,plant);
            assertFalse(cover.canSurvive(level,ABOVE));
            assertTrue(SubBiomeDecoration.SurfacePlants.springDryCover(level,ABOVE,cover));
            assertTrue(cover.isAir());
            assertEquals(1,writes);
        }
    }

    @Test void unchangedApronFollowsVanillaSupportAndStaleCoverIsPreserved() {
        for(var plant:dry) {
            var level=column(Blocks.SAND,plant);
            boolean supported=cover.canSurvive(level,ABOVE);
            assertTrue(SubBiomeDecoration.SurfacePlants.springDryCover(level,ABOVE,cover));
            assertEquals(supported,cover.is(plant));
            var changed=column(Blocks.WATER,Blocks.CHEST);
            assertTrue(SubBiomeDecoration.SurfacePlants.springDryCover(changed,ABOVE,plant.defaultBlockState()));
            assertSame(Blocks.CHEST.defaultBlockState(),cover);
            assertEquals(0,writes);
        }
    }

    @Test void otherCoverKeepsItsOriginalHandling() {
        for(var block:new Block[]{Blocks.AIR,Blocks.WATER,Blocks.CHEST,Blocks.OAK_PLANKS,
                Blocks.SNOW,Blocks.SHORT_GRASS,Blocks.POPPY,Blocks.POTTED_DEAD_BUSH}) {
            var level=column(Blocks.CALCITE,block);
            assertFalse(SubBiomeDecoration.SurfacePlants.springDryCover(level,ABOVE,cover));
            assertEquals(0,writes);
        }
    }
}
