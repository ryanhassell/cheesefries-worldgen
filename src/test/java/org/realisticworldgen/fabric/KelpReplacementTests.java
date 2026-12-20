package org.realisticworldgen.fabric;

import java.lang.reflect.Proxy;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class KelpReplacementTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void restoresWaterThroughFirstKelpTipOnly() {
        var stem=Blocks.KELP_PLANT.defaultBlockState();
        var tip=Blocks.KELP.defaultBlockState();
        check(3,stem,stem,tip,tip);
        check(1,tip,stem);
    }

    @Test void onlyImmediateUpperSeagrassHalfWasDisplaced() {
        var lower=Blocks.TALL_SEAGRASS.defaultBlockState().setValue(BlockStateProperties.DOUBLE_BLOCK_HALF,DoubleBlockHalf.LOWER);
        var upper=lower.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF,DoubleBlockHalf.UPPER);
        check(1,upper,lower,upper);
        check(0,lower,upper);
        check(0,Blocks.SEAGRASS.defaultBlockState());
    }

    @Test void neverCrossesOpenWaterOrSurface() {
        check(0,Blocks.WATER.defaultBlockState(),Blocks.KELP.defaultBlockState());
        check(1,Blocks.KELP_PLANT.defaultBlockState());
        check(0);
    }

    /** Only the cells above the new plant, through the water surface, are accessible. */
    private static void check(int expectedWrites,BlockState... cells) {
        int[] writes={0};
        int top=51;
        var level=(WorldGenLevel)Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class},(proxy,method,args)->{
                    var p=(BlockPos)args[0];
                    assertEquals(-17,p.getX());
                    assertEquals(15,p.getZ());
                    int i=p.getY()-top-1;
                    assertTrue(i>=0&&i<cells.length);
                    return switch(method.getName()) {
                        case "getBlockState" -> cells[i];
                        case "setBlock" -> {
                            assertEquals(writes[0]++,i);
                            assertSame(Blocks.WATER.defaultBlockState(),args[1]);
                            cells[i]=(BlockState)args[1];
                            yield true;
                        }
                        default -> throw new AssertionError(method);
                    };
                });
        KelpForestDecoration.clearDisplacedPlant(level,new BlockPos.MutableBlockPos(),-17,15,top,top+cells.length);
        assertEquals(expectedWrites,writes[0]);
    }
}
