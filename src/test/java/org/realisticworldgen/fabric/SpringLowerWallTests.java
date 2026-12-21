package org.realisticworldgen.fabric;

import java.lang.reflect.Proxy;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SpringLowerWallTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    // Water at 67..70 next to a shallower column built from 69. Its support at 68
    // does not tell us whether water at 67 can escape beneath the neighbouring bed.
    private static boolean holds(BlockState belowSupport) {
        var level=(BlockGetter)Proxy.newProxyInstance(BlockGetter.class.getClassLoader(),
                new Class<?>[]{BlockGetter.class},(proxy,method,args)->{
                    assertEquals("getBlockState",method.getName());
                    var pos=(BlockPos)args[0];
                    assertEquals(16,pos.getX());
                    assertEquals(-1,pos.getZ());
                    assertTrue(pos.getY()==67||pos.getY()==68);
                    return pos.getY()==67?belowSupport:Blocks.CALCITE.defaultBlockState();
                });
        return SubBiomeDecoration.SpringWall.holdsBelow(level,16,-1,66,69);
    }

    @Test void rejectsCaveAndPartialBlocksUnderSolidSupport() {
        assertFalse(holds(Blocks.CAVE_AIR.defaultBlockState()));
        assertFalse(holds(Blocks.OAK_SLAB.defaultBlockState()));
        assertFalse(holds(Blocks.CHEST.defaultBlockState()));
    }

    @Test void acceptsSealedGroundAndExistingStillWaterOnly() {
        assertTrue(holds(Blocks.CALCITE.defaultBlockState()));
        assertTrue(holds(Blocks.BARREL.defaultBlockState()));
        assertTrue(holds(Blocks.WATER.defaultBlockState()));
        assertFalse(holds(Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL,1)));
        assertFalse(holds(Blocks.LAVA.defaultBlockState()));
    }

    @Test void noSideReadWhenTheNeighbourFillsToWaterDepth() {
        var unreadable=(BlockGetter)Proxy.newProxyInstance(BlockGetter.class.getClassLoader(),
                new Class<?>[]{BlockGetter.class},(proxy,method,args)->{throw new AssertionError(method);});
        assertTrue(SubBiomeDecoration.SpringWall.holdsBelow(unreadable,16,-1,66,67));
        assertTrue(SubBiomeDecoration.SpringWall.holdsBelow(unreadable,16,-1,66,64));
    }
}
