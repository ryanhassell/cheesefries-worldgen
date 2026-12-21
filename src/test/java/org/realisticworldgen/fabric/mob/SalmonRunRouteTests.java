package org.realisticworldgen.fabric.mob;

import java.lang.reflect.Proxy;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SalmonRunRouteTests {
    private static final BlockPos AT=new BlockPos(15,86,4);

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static LevelReader river(Predicate<BlockPos> loaded,Function<BlockPos,Block> blocks) {
        return (LevelReader)Proxy.newProxyInstance(LevelReader.class.getClassLoader(),new Class<?>[]{LevelReader.class},
                (proxy,method,args)->{
                    if(method.getName().equals("hasChunkAt"))
                        return loaded.test(args.length==1?(BlockPos)args[0]:new BlockPos((int)args[0],86,(int)args[1]));
                    assertEquals("getBlockState",method.getName());
                    var at=(BlockPos)args[0];
                    assertTrue(loaded.test(at),"read beyond loaded river");
                    return blocks.apply(at).defaultBlockState();
                });
    }

    @Test void deepLevelPoolIsNotAWaterfall() {
        var level=river(p->true,p->p.getY()<=90?Blocks.WATER:Blocks.AIR);
        assertNull(SalmonRunGoal.fallAhead(level,AT,1,0));
        assertNull(SalmonRunGoal.fallAhead(level,AT.above(4),1,0));
    }

    @Test void upstreamSheetRequiresLoadedWaterAboveTheSurface() {
        Function<BlockPos,Block> sheet=p->p.getY()<=86||p.getX()==17&&p.getZ()==4&&p.getY()<=89?Blocks.WATER:Blocks.AIR;
        var level=river(p->true,sheet);
        assertEquals(new BlockPos(17,90,4),SalmonRunGoal.fallAhead(level,AT,1,0));
        assertNull(SalmonRunGoal.fallAhead(level,AT,-1,0));
        assertNull(SalmonRunGoal.fallAhead(river(p->p.getX()<16,sheet),AT,1,0));
    }

    @Test void fishFindsGravelThroughOneToThreeBlocksOfWater() {
        for(int depth=1;depth<=4;depth++) {
            var bed=AT.below(depth);
            var level=river(p->true,p->p.equals(bed)?Blocks.GRAVEL:Blocks.WATER);
            assertEquals(depth<=3?bed:null,SalmonRunGoal.bedBelow(level,AT));
        }
    }

    @Test void noDiggingThroughObstaclesOrUnloadedCells() {
        for(var stop:new Block[]{Blocks.CHEST,Blocks.STONE,Blocks.AIR,Blocks.MUD}) {
            var level=river(p->true,p->p.equals(AT)?Blocks.WATER:p.equals(AT.below())?stop:Blocks.GRAVEL);
            assertNull(SalmonRunGoal.bedBelow(level,AT));
        }
        assertNull(SalmonRunGoal.bedBelow(river(p->false,p->Blocks.GRAVEL),AT));
    }
}
