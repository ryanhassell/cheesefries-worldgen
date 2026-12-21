package org.realisticworldgen.client;

import java.lang.reflect.Proxy;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ReddThrowsTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static BlockGetter column(BlockState bed) {
        return (BlockGetter)Proxy.newProxyInstance(BlockGetter.class.getClassLoader(),new Class<?>[]{BlockGetter.class},
                (proxy,method,args)->{
                    assertEquals("getBlockState",method.getName());
                    int y=((BlockPos)args[0]).getY();
                    assertTrue(y>=70,"Looked through the bed");
                    return y==70?bed:Blocks.WATER.defaultBlockState();
                });
    }

    @Test void sameBedBeforeAndAfterWaterlogging() {
        // Like the pit and tail, a waterlogged slab is solid and contains water. No mod registry required.
        var wet=Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true);
        assertTrue(wet.isSolid()&&!wet.getFluidState().isEmpty());
        var pos=new BlockPos(-7,70,5);
        for(var bed:new BlockState[]{Blocks.GRAVEL.defaultBlockState(),wet}) {
            for(int depth=1;depth<=3;depth++) {
                var cursor=pos.above(depth).mutable();
                var found=ReddThrows.bedBelow(column(bed),cursor);
                cursor.move(0,-1,0);
                assertEquals(pos,found);
            }
        }
    }

    @Test void noThrowThroughAirOrWithoutAShallowBed() {
        var gravel=column(Blocks.GRAVEL.defaultBlockState());
        assertNull(ReddThrows.bedBelow(gravel,new BlockPos.MutableBlockPos(0,70,0)));
        assertNull(ReddThrows.bedBelow(gravel,new BlockPos.MutableBlockPos(0,70+ReddThrows.BED_SEARCH,0)));
        assertNull(ReddThrows.bedBelow(column(Blocks.AIR.defaultBlockState()),new BlockPos.MutableBlockPos(0,72,0)));
    }
}
