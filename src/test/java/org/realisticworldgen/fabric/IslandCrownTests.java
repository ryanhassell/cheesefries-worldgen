package org.realisticworldgen.fabric;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IslandCrownTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    static final class Bank {
        final Map<BlockPos,BlockState> cells=new HashMap<>();
        int writes;
        final WorldGenLevel level=(WorldGenLevel)Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{WorldGenLevel.class},(proxy,method,args)->{
                    BlockPos p=(BlockPos)args[0];
                    assertEquals(0,p.getX()>>4);
                    assertEquals(0,p.getZ()>>4);
                    return switch(method.getName()) {
                        case "getBlockState" -> cells.getOrDefault(p,Blocks.AIR.defaultBlockState());
                        case "setBlock" -> {
                            assertNull(cells.put(p,(BlockState)args[1]));
                            writes++;
                            yield true;
                        }
                        default -> throw new AssertionError(method);
                    };
                });
    }

    @Test void aTreeRollOverLowBankOrWaterIsNotATree() {
        var kind=RiverDecorPainters.Kind.ISLAND;
        assertTrue(MultiThreadPainter.treeSite(847,6,10));
        assertEquals(MultiThreadPainter.Growth.NONE,MultiThreadPainter.growth(847,kind,.5,6,10,false));
        assertEquals(MultiThreadPainter.Growth.CANOPY,MultiThreadPainter.growth(847,kind,1,5,10,true));
        var bank=new Bank();
        var ground=new BlockPos(6,144,10);
        var side=ground.west().above(3);
        RiverMarginDecoration.finishCrowns(bank.level,List.of(),List.of(side));
        // Even an accepted stem cannot support a leaf if the write failed or the bank drops away.
        RiverMarginDecoration.finishCrowns(bank.level,List.of(ground,ground.below(5)),List.of(side));
        assertEquals(0,bank.writes);
    }

    @Test void onlyTouchingLeavesOnClearColumnsAreAdded() {
        var bank=new Bank();
        var ground=new BlockPos(6,144,10);
        var tree=MultiThreadPainter.stack(MultiThreadPainter.Growth.TREE);
        for(int i=0;i<tree.length;i++) bank.cells.put(ground.above(i+1),tree[i]);
        var west=ground.west().above(3);
        var east=ground.east().above(4);
        var occupied=ground.north().above(3);
        bank.cells.put(occupied,Blocks.STONE.defaultBlockState());
        RiverMarginDecoration.finishCrowns(bank.level,List.of(ground),
                List.of(west,east,occupied,ground.south().above(6),ground.south(2).above(3)));
        assertEquals(2,bank.writes);
        for(var leaf:List.of(west,east)) {
            assertTrue(bank.cells.get(leaf).is(Blocks.OAK_LEAVES));
            assertTrue(bank.cells.get(leaf).getValue(LeavesBlock.PERSISTENT));
        }
        assertTrue(bank.cells.get(occupied).is(Blocks.STONE));
    }

    @Test void oppositeBankInAnotherChunkCannotSupplyAnUnconfirmedTrunk() {
        assertTrue(MultiThreadPainter.treeSite(-8017371772679740918L,17264,10486));
        assertEquals(0,17264&15);
        var bank=new Bank();
        // A pending leaf at the equivalent chunk-local edge must not query x=16.
        RiverMarginDecoration.finishCrowns(bank.level,List.of(new BlockPos(4,144,6)),
                List.of(new BlockPos(15,147,6)));
        assertEquals(0,bank.writes);
    }
}
