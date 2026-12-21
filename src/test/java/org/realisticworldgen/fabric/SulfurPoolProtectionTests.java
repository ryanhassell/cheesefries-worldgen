package org.realisticworldgen.fabric;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.SubBiomeDecoration.SulfurPools;

import static org.junit.jupiter.api.Assertions.*;

class SulfurPoolProtectionTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private final BlockPos top=new BlockPos(15,66,-1);
    private final Map<BlockPos,BlockState> cells=new HashMap<>();
    private final List<BlockPos> writes=new ArrayList<>();
    private BlockPos denied;
    private boolean change;

    private boolean fill(int depth) {
        var level=(WorldGenLevel)Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class},(proxy,method,args)->{
                    var pos=(BlockPos)args[0];
                    assertEquals(top.getX(),pos.getX());
                    assertEquals(top.getZ(),pos.getZ());
                    assertTrue(pos.getY()>=top.getY()-depth&&pos.getY()<=top.getY());
                    if(method.getName().equals("getBlockState"))
                        return cells.getOrDefault(pos,Blocks.SANDSTONE.defaultBlockState());
                    assertEquals("setBlock",method.getName());
                    if(pos.equals(denied))return false;
                    writes.add(pos.immutable());
                    cells.put(pos.immutable(),(BlockState)args[1]);
                    if(change)cells.put(top,Blocks.CHEST.defaultBlockState());
                    return true;
                });
        return SulfurPools.fill(level,top,depth,Blocks.CALCITE.defaultBlockState());
    }

    @Test void rejectTheWholeCutBeforeChangingBedOrWater() {
        for(int depth=1;depth<=2;depth++)for(int d=0;d<=depth;d++)
            for(var block:List.of(Blocks.CHEST,Blocks.BARREL,Blocks.SPAWNER,Blocks.LAVA,Blocks.AIR)) {
                cells.clear();
                cells.put(top.below(d),block.defaultBlockState());
                assertFalse(fill(depth));
                assertTrue(cells.get(top.below(d)).is(block));
                assertTrue(writes.isEmpty());
            }
    }

    @Test void refusedBedCannotLeaveWater() {
        denied=top.below(2);
        assertFalse(fill(2));
        assertTrue(writes.isEmpty());
    }

    @Test void refusedLowerWaterDoesNotLeaveAFloatingUpperSource() {
        denied=top.below();
        assertFalse(fill(2));
        assertEquals(List.of(top.below(2)),writes);
        assertTrue(cells.get(top.below(2)).is(Blocks.CALCITE));
    }

    @Test void recheckAfterWritingBed() {
        change=true;
        assertFalse(fill(1));
        assertEquals(List.of(top.below()),writes);
        assertTrue(cells.get(top).is(Blocks.CHEST));
    }

    @Test void validCutFillsBottomUpWithinTheOwner() {
        assertTrue(fill(2));
        assertEquals(List.of(top.below(2),top.below(),top),writes);
        assertTrue(cells.get(top.below(2)).is(Blocks.CALCITE));
        assertTrue(cells.get(top.below()).is(Blocks.WATER));
        assertTrue(cells.get(top).is(Blocks.WATER));
    }

    @Test void lavaNeedsAnIntactMineralSeal() {
        assertTrue(SulfurPools.seal(Blocks.SANDSTONE.defaultBlockState()));
        for(var block:List.of(Blocks.AIR,Blocks.BARREL,Blocks.CHEST,Blocks.WATER))
            assertFalse(SulfurPools.seal(block.defaultBlockState()));
    }
}
