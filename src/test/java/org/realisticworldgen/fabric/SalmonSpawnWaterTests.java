package org.realisticworldgen.fabric;

import java.lang.reflect.Proxy;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SalmonSpawnWaterTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final BlockPos BED=new BlockPos(-4382,99,4444);

    private static LevelReader column(boolean loaded,BlockState... water) {
        return (LevelReader)Proxy.newProxyInstance(LevelReader.class.getClassLoader(),new Class<?>[]{LevelReader.class},
                (proxy,method,args)->{
                    var pos=(BlockPos)args[0];
                    assertEquals(BED.getX(),pos.getX());
                    assertEquals(BED.getZ(),pos.getZ());
                    if(method.getName().equals("hasChunkAt")) return loaded;
                    assertTrue(loaded);
                    assertEquals("getBlockState",method.getName());
                    int i=pos.getY()-BED.getY()-1;
                    if(i<0) return Blocks.GRAVEL.defaultBlockState();
                    return i<water.length?water[i]:Blocks.AIR.defaultBlockState();
                });
    }

    @Test void seagrassOverRunGravelDoesNotCostTheLowerAttempt() {
        // Recorded cover at SMALL 847, then the same cover in a two-deep riffle.
        var water=Blocks.WATER.defaultBlockState();
        var grass=Blocks.SEAGRASS.defaultBlockState();
        var site=column(true,grass,water,water);
        assertTrue(SalmonRun.spawnColumn(site,BED.above(2)));
        assertTrue(SalmonRun.spawnColumn(site,BED.above(3)));
        assertTrue(SalmonRun.spawnColumn(column(true,grass,water),BED.above(2)));
        assertTrue(SalmonRun.spawnColumn(column(true,water,water),BED.above(2)));
        assertFalse(SalmonRun.spawnColumn(site,BED.above()));
        assertFalse(SalmonRun.spawnColumn(site,BED.above(4)));
    }

    @Test void bothHalvesOfTallSeagrassAreSwimmable() {
        var lower=Blocks.TALL_SEAGRASS.defaultBlockState();
        var upper=lower.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF,DoubleBlockHalf.UPPER);
        assertTrue(SalmonRun.spawnColumn(column(true,lower,upper),BED.above(2)));
        assertTrue(SalmonRun.spawnColumn(column(true,lower,upper,Blocks.WATER.defaultBlockState()),BED.above(3)));
    }

    @Test void obstaclesDryBedsAndUnloadedColumnsAreStillRejected() {
        var water=Blocks.WATER.defaultBlockState();
        var slab=Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true);
        for(var obstruction:new BlockState[]{slab,Blocks.STONE.defaultBlockState(),Blocks.KELP.defaultBlockState()}) {
            assertFalse(SalmonRun.spawnColumn(column(true,obstruction,water),BED.above(2)));
            assertFalse(SalmonRun.spawnColumn(column(true,water,obstruction),BED.above(2)));
            assertFalse(SalmonRun.spawnColumn(column(true,water,water,obstruction),BED.above(2)));
        }
        assertFalse(SalmonRun.spawnColumn(column(false,water,water),BED.above(2)));
        assertFalse(SalmonRun.spawnColumn(column(true,Blocks.AIR.defaultBlockState(),water),BED.above(2)));
        assertFalse(SalmonRun.spawnColumn(column(true,water),BED.above()));
    }
}
