package org.realisticworldgen.fabric;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BioBayDecorationTests {
    private static final int SEA=63;

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    // A vanilla multiface block lets these tests run without registering mod blocks.
    private final MultifaceBlock crust=(MultifaceBlock)Blocks.GLOW_LICHEN;
    private final Map<BlockPos,BlockState> blocks=new HashMap<>();
    private final WorldGenLevel level=(WorldGenLevel)Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
            new Class<?>[]{WorldGenLevel.class},(proxy,method,args)->{
                var p=(BlockPos)args[0];
                var state=blocks.getOrDefault(p,(p.getY()<=SEA?Blocks.WATER:Blocks.AIR).defaultBlockState());
                return switch(method.getName()) {
                    case "getBlockState" -> state;
                    case "getFluidState" -> state.getFluidState();
                    default -> throw new AssertionError(method);
                };
            });

    private BlockState place(BlockPos p) {
        return BioBayDecoration.crust(level,99,p,SEA,crust);
    }

    @Test void splashNeedsTheMatchingWaterloggedFaceAtSeaLevel() {
        int hits=0;
        for(int x=0;x<128;x++) {
            blocks.clear();
            var wet=new BlockPos(x,SEA,0);
            var dry=wet.above();
            blocks.put(wet.north(),Blocks.MANGROVE_LOG.defaultBlockState());
            blocks.put(dry.north(),Blocks.MANGROVE_LOG.defaultBlockState());
            assertNull(place(dry));
            var base=place(wet);
            if(base==null) continue;
            assertTrue(base.getFluidState().isSource());
            blocks.put(wet,base);
            var splash=place(dry);
            if(splash==null) continue;
            hits++;
            assertTrue(splash.getFluidState().isEmpty());
            assertTrue(MultifaceBlock.hasFace(splash,Direction.NORTH));
            blocks.put(wet,base.setValue(MultifaceBlock.WATERLOGGED,false));
            assertNull(place(dry));
            blocks.put(wet,base.setValue(MultifaceBlock.getFaceProperty(Direction.NORTH),false)
                    .setValue(MultifaceBlock.getFaceProperty(Direction.EAST),true));
            assertNull(place(dry));
            blocks.put(wet,Blocks.SCULK_VEIN.defaultBlockState().setValue(MultifaceBlock.getFaceProperty(Direction.NORTH),true)
                    .setValue(MultifaceBlock.WATERLOGGED,true));
            assertNull(place(dry));
        }
        assertTrue(hits>0);
    }

    @Test void aLateMangroveAddsTheSameFaceAsAnEarlyOne() {
        int pairs=0;
        for(int x=0;x<128;x++) {
            blocks.clear();
            var p=new BlockPos(x,SEA-1,0);
            blocks.put(p.north(),Blocks.MANGROVE_LOG.defaultBlockState());
            var first=place(p);
            if(first==null) continue;
            blocks.put(p.east(),Blocks.MANGROVE_ROOTS.defaultBlockState());
            var together=place(p);
            if(!MultifaceBlock.hasFace(together,Direction.EAST)) continue;
            pairs++;
            blocks.put(p,first);
            assertSame(together,place(p));
            blocks.put(p,together);
            assertNull(place(p));
        }
        assertTrue(pairs>0);
    }
}
