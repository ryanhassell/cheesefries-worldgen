package org.realisticworldgen.fabric.mob;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SalmonReddWarningTests {
    @BeforeAll static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private int reads;
    private boolean missing;
    private BlockPos changed;
    private Block replacement=Blocks.STONE;
    private final LevelReader level=(LevelReader)Proxy.newProxyInstance(LevelReader.class.getClassLoader(),
            new Class<?>[]{LevelReader.class},(proxy,m,args)->switch(m.getName()) {
                case "hasChunk"->!missing||(int)args[0]!=1;
                case "getMinY"->-64;
                case "getHeight"->384;
                case "getBlockState"->{
                    var pos=(BlockPos)args[0];
                    assertFalse(missing&&pos.getX()>=16);
                    reads++;
                    yield (pos.equals(changed)?replacement:Blocks.WATER).defaultBlockState();
                }
                default->{
                    if(m.isDefault()) yield InvocationHandler.invokeDefault(proxy,m,args);
                    throw new AssertionError(m);
                }
            });

    private static AABB body(Vec3 at) {
        return new AABB(at,at.add(0,.4,0)).inflate(.35,0,.35);
    }

    @Test void aSingleWarningTurnsReachesAndReturnsWithinTheOriginalLookInterval() {
        // The ordinary 847 run's tail, with controlled nearby rivals and clear water.
        var origin=new Vec3(-4381.5,100.4,4453.5);
        for(int i=0;i<16;i++)for(int yaw0=0;yaw0<360;yaw0+=45) {
            float yaw=yaw0;
            var dir=Vec3.directionFromRotation(0,i*22.5F);
            var rival=body(origin.add(dir.scale(1.65)));
            var guard=body(origin);
            var warning=new SalmonReddWarning(77,origin,yaw,3400);
            int shoves=0;
            for(int tick=0;tick<=SalmonReddWarning.LAST;tick++) {
                var step=warning.step(level,guard,tick<=7?rival:null,yaw,3400+tick);
                assertNotNull(step);
                assertTrue(Math.abs(Mth.wrapDegrees(step.yaw()-yaw))<=32.001);
                assertTrue(step.motion().length()<=.115001);
                assertEquals(0,step.motion().y);
                guard=guard.move(step.motion());
                yaw=step.yaw();
                assertFalse(guard.intersects(rival));
                assertTrue(guard.getBottomCenter().distanceTo(origin)<.47);
                if(step.shove().lengthSqr()>0) {
                    assertEquals(7,tick);
                    assertEquals(.18,step.shove().dot(dir),1e-5);
                    assertTrue(guard.getBottomCenter().distanceTo(origin)>.22);
                    shoves++;
                }
            }
            assertEquals(1,shoves);
            assertEquals(0,Mth.wrapDegrees(yaw-yaw0),.001);
            assertEquals(0,origin.distanceTo(guard.getBottomCenter()),1e-6);
            assertNull(warning.step(level,guard,rival,yaw,3416));
        }
    }

    @Test void aBankAChunkBoundaryAndALostRivalStopTheWarning() {
        var at=new Vec3(14.8,64.2,8.5);
        var warning=new SalmonReddWarning(9,at,-90,101);
        var guard=body(at);
        var rival=body(at.add(1.6,0,0));
        changed=new BlockPos(15,64,8);
        for(int age=0;age<=7;age++) {
            for(var obstacle:new Block[]{Blocks.STONE,Blocks.AIR,Blocks.OAK_FENCE,Blocks.ICE}) {
                replacement=obstacle;
                assertNull(warning.step(level,guard,rival,-90,101+age));
            }
            replacement=Blocks.SEAGRASS;
            assertNotNull(warning.step(level,guard,rival,-90,101+age));
            reads=0;
            missing=true;
            assertNull(warning.step(level,guard,rival,-90,101+age));
            assertNull(warning.step(level,guard,null,-90,101+age));
            assertEquals(0,reads);
            missing=false;
        }
        changed=new BlockPos(17,64,8); // exit blocked behind the rival
        replacement=Blocks.STONE;
        assertNull(warning.step(level,guard,rival,-90,108));
        changed=new BlockPos(15,64,8);
        assertNull(warning.step(level,guard.move(.3,0,0),null,-90,110));
    }

    @Test void noShoveThroughADepthChangeOutOfRangeOrFacingAway() {
        var at=new Vec3(8,64.15,8);
        var warning=new SalmonReddWarning(9,at,90,100);
        var guard=body(at);
        for(var point:new Vec3[]{at,at.add(2.21,0,0),at.add(1,.66,0),at.add(1,-.66,0)}) {
            assertFalse(SalmonReddWarning.near(at,point));
            assertNull(warning.step(level,guard,body(point),90,106));
        }
        assertNull(warning.step(level,guard.move(.9,0,0),null,90,109));
        assertEquals(0,reads);
        assertEquals(Vec3.ZERO,warning.step(level,guard,body(at.add(1.5,0,0)),90,107).shove());
        assertEquals(Vec3.ZERO,warning.step(level,guard,body(at.add(2,0,0)),-90,107).shove());
    }
}
