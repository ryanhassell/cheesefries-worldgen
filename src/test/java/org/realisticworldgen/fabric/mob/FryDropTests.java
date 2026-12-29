package org.realisticworldgen.fabric.mob;

import java.lang.reflect.Proxy;
import java.util.function.Function;
import java.util.function.IntPredicate;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.RiverFlowSample;

import static org.junit.jupiter.api.Assertions.*;

class FryDropTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final BlockPos START=new BlockPos(0,100,0);
    private static final BlockPos WEST=START.west(FryGoal.LOOK);

    private static RiverFlowSample current(float dx,float dz,float speed,int top) {
        return new RiverFlowSample(7,dx,dz,speed,1,speed,0,-1,0,0,top-2,top);
    }

    private static LevelReader reach(IntPredicate loaded,Function<BlockPos,BlockState> blocks) {
        return (LevelReader)Proxy.newProxyInstance(LevelReader.class.getClassLoader(),new Class<?>[]{LevelReader.class},
                (proxy,method,args)->{
                    if(method.getName().equals("hasChunkAt")) return loaded.test((int)args[0]);
                    assertEquals("getBlockState",method.getName());
                    var pos=(BlockPos)args[0];
                    assertTrue(loaded.test(pos.getX()));
                    return blocks.apply(pos);
                });
    }

    @Test void aLevelTreadFollowsTheCurrentInEitherDirection() {
        var level=reach(x->true,p->Blocks.WATER.defaultBlockState());
        FryGoal.Surface flat=(x,z)->100;
        assertEquals(WEST,FryGoal.downstream(level,START,current(-1,0,.06F,100),flat));
        assertEquals(START.east(FryGoal.LOOK),FryGoal.downstream(level,START,current(1,0,.06F,100),flat));
        // Direction from the Small 847 journey replay, applied to a controlled level pool.
        var bend=current(-.86008537F,.5101501F,.06905928F,100);
        assertEquals(START.offset(-5,0,5),FryGoal.downstream(level,START,bend,flat));
    }

    @Test void noCompassBiasInSlackMissingOrOutOfHeightFlow() {
        var dry=reach(x->true,p->fail("no qualifying direction"));
        for(var flow:new RiverFlowSample[]{null,current(-1,0,0,100),current(-1,0,.002F,100),
                current(-1,0,.06F,99),current(-1,0,.06F,103)}) {
            assertNull(FryGoal.downstream(dry,START,flow,(x,z)->100));
        }
    }

    @Test void theNearerChunkCannotSendFryUphillWhenAnOutletIsUnloaded() {
        for(int edge:new int[]{0,-16}) {
            var from=new BlockPos(edge,100,0);
            var level=reach(x->x>=edge,p->fail("uphill water queried"));
            var probes=new int[1];
            assertNull(FryGoal.downstream(level,from,current(1,0,.06F,100),(x,z)->{
                assertTrue(x>=edge,"unloaded terrain sampled");
                probes[0]++;
                return x==edge&&z==0?100:101;
            }));
            assertEquals(6,probes[0]); // origin and five loaded bearings
        }
    }

    @Test void realDropsWinOverLevelWaterAndNeedNoFlowPacket() {
        var level=reach(x->true,p->Blocks.SEAGRASS.defaultBlockState());
        for(var flow:new RiverFlowSample[]{null,current(1,0,.06F,100)}) {
            assertEquals(WEST.below(),FryGoal.downstream(level,START,flow,(x,z)->x==-FryGoal.LOOK?99:100));
        }
        assertEquals(WEST.below(),FryGoal.downstream(level,START,null,
                (x,z)->x==-FryGoal.LOOK?99:Double.NaN));
    }

    @Test void aWaterloggedBarrierCannotBeatOpenPlantCover() {
        var slab=Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true);
        var level=reach(x->true,p->p.getX()==-FryGoal.LOOK?slab:Blocks.SEAGRASS.defaultBlockState());
        var bend=current(-.8F,.6F,.07F,100);
        assertEquals(START.offset(-5,0,5),FryGoal.downstream(level,START,bend,
                (x,z)->x==-FryGoal.LOOK?99:100));
    }
}
