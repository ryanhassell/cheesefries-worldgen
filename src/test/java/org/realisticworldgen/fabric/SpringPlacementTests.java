package org.realisticworldgen.fabric;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PotentSulfurBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.PotentSulfurState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.SubBiomes;

import static org.junit.jupiter.api.Assertions.*;

class SpringPlacementTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void mineralShellAndDormantVentAreCompleteBeforeFilling() {
        var blocks=new HashMap<BlockPos,BlockState>();
        var level=(WorldGenLevel)Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class},(proxy,method,args)->{
                    if(!method.getName().equals("setBlock")) throw new AssertionError(method);
                    var pos=(BlockPos)args[0];
                    var state=(BlockState)args[1];
                    if(state.is(Blocks.WATER)) {
                        assertTrue(blocks.get(pos.below()).isSolidRender());
                        assertTrue(state.getFluidState().isSource());
                    }
                    blocks.put(pos.immutable(),state);
                    return true;
                });
        for(int n=0;n<128;n++) {
            int x=-32+6+n%4,z=16+6+(n/4)%4;
            var pool=new SubBiomes.SpringPool(-8017371772679740918L+n,x,z);
            blocks.clear();
            SubBiomeDecoration.SpringBlocks.place(level,pool,99);
            var vent=new BlockPos(x,99,z);
            assertTrue(blocks.get(vent.below()).is(Blocks.MAGMA_BLOCK));
            assertTrue(blocks.get(vent).is(Blocks.POTENT_SULFUR));
            assertEquals(PotentSulfurState.DORMANT,blocks.get(vent).getValue(PotentSulfurBlock.STATE));
            assertTrue(blocks.get(vent.above()).is(Blocks.WATER));
            for(var entry:blocks.entrySet()) {
                var pos=entry.getKey();
                assertEquals(-2,pos.getX()>>4);
                assertEquals(1,pos.getZ()>>4);
                assertTrue(pool.contains(pos.getX()-x,pos.getZ()-z));
                assertTrue(pos.getY()>=97&&pos.getY()<=103);
                if(!entry.getValue().is(Blocks.WATER)) continue;
                assertEquals(100,pos.getY());
                assertTrue(blocks.get(pos.above()).isAir());
                for(var d:Direction.Plane.HORIZONTAL) {
                    var side=blocks.get(pos.relative(d));
                    assertNotNull(side);
                    assertTrue(side.is(Blocks.WATER)||side.is(Blocks.CALCITE));
                }
            }
        }
    }
}
