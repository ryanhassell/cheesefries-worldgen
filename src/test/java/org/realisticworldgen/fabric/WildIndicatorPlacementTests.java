package org.realisticworldgen.fabric;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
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

class WildIndicatorPlacementTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private final BlockPos above=new BlockPos(-1,65,16);
    private final Map<BlockPos,BlockState> column=new HashMap<>();
    private int writes;
    private boolean denied;

    private void clear(BlockState expected) {
        var level=(WorldGenLevel)Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class},(proxy,method,args)->{
                    var pos=(BlockPos)args[0];
                    assertEquals(above.getX(),pos.getX());
                    assertEquals(above.getZ(),pos.getZ());
                    if(method.getName().equals("getBlockState")) return column.getOrDefault(pos,Blocks.AIR.defaultBlockState());
                    assertEquals("setBlock",method.getName());
                    assertTrue(pos.equals(above)||pos.equals(above.above()));
                    assertTrue(((BlockState)args[1]).isAir());
                    writes++;
                    if(denied) return false;
                    column.remove(pos);
                    return true;
                });
        SubBiomeDecoration.SurfacePlants.clear(level,above,expected);
    }

    @Test void mineralFloorInvalidatesAnOrdinaryNonReplaceableFlower() {
        // Same vanilla FlowerBlock class and survival rule as all four wild indicators.
        var flower=Blocks.POPPY.defaultBlockState();
        assertFalse(flower.canBeReplaced());
        column.put(above.below(),Blocks.CALCITE.defaultBlockState());
        column.put(above,flower);
        column.put(above.above(),flower);
        clear(flower);
        assertEquals(1,writes);
        assertFalse(column.containsKey(above));
        assertSame(flower,column.get(above.above()));
    }

    @Test void staleCoverPotsAndWaterStayUntouched() {
        var pot=Blocks.POTTED_POPPY.defaultBlockState();
        column.put(above,pot);
        clear(Blocks.POPPY.defaultBlockState());
        clear(pot);
        for(var block:new net.minecraft.world.level.block.Block[]{Blocks.WATER,Blocks.CHEST,Blocks.OAK_PLANKS}) {
            column.put(above,block.defaultBlockState());
            clear(column.get(above));
        }
        assertEquals(0,writes);
    }

    @Test void onlyACompletedRemovalCanClearTheMatchingUpperHalf() {
        var half=BlockStateProperties.DOUBLE_BLOCK_HALF;
        var lower=Blocks.TALL_GRASS.defaultBlockState().setValue(half,DoubleBlockHalf.LOWER);
        var upper=lower.setValue(half,DoubleBlockHalf.UPPER);
        column.put(above,lower);
        column.put(above.above(),upper);
        denied=true;
        clear(lower);
        assertEquals(1,writes);
        assertSame(upper,column.get(above.above()));
        denied=false;
        clear(lower);
        assertTrue(column.isEmpty());
        column.put(above,lower);
        column.put(above.above(),lower);
        clear(lower);
        assertSame(lower,column.get(above.above()));
    }
}
