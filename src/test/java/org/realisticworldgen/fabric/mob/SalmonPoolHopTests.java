package org.realisticworldgen.fabric.mob;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.mob.SalmonPoolHop.Motion.*;

class SalmonPoolHopTests {
    @BeforeAll static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static final double TOP=64+8.0/9;
    private int missing=Integer.MAX_VALUE,reads;
    private BlockPos obstacle;
    private BlockState state(BlockPos p) {
        assertNotEquals(missing,p.getX()>>4,"unloaded bank read");
        reads++;
        if(p.equals(obstacle)) return Blocks.STONE.defaultBlockState();
        return (p.getY()>64?Blocks.AIR:p.getY()>=62?Blocks.WATER:Blocks.GRAVEL).defaultBlockState();
    }
    private final LevelReader level=(LevelReader)Proxy.newProxyInstance(LevelReader.class.getClassLoader(),
            new Class<?>[]{LevelReader.class},(proxy,m,args)->switch(m.getName()) {
                case "hasChunk"->(int)args[0]!=missing;
                case "getMinY"->-64;
                case "getHeight"->384;
                case "getBlockState"->state((BlockPos)args[0]);
                case "getFluidState"->state((BlockPos)args[0]).getFluidState();
                default->{
                    if(m.isDefault()) yield InvocationHandler.invokeDefault(proxy,m,args);
                    throw new AssertionError(m);
                }
            });

    private static AABB body(double y) {return new AABB(15.15,y,-.85,15.85,y+.4,-.15);}

    @Test void noHopDuringSpawningChecksBurstsOrKnockback() {
        assertEquals(2400,SalmonRunGoal.PORPOISE_ODDS);
        assertTrue(SalmonPoolHop.window(55,.03,Vec3.ZERO));
        for(int i=1;i<=SalmonRunGoal.HOLD_MAX;i++) if(SalmonRunGoal.restProbeWindow(i))
            assertFalse(SalmonPoolHop.window(i,.03,Vec3.ZERO));
        assertFalse(SalmonPoolHop.window(55,.09,Vec3.ZERO));
        assertFalse(SalmonPoolHop.window(55,0,new Vec3(.12,0,0)));
        assertFalse(SalmonPoolHop.window(55,0,new Vec3(0,.16,0)));
    }

    @Test void checkTheWholeBodyAndLandingBeforeLeavingWater() {
        var center=body(63.25);
        assertNotNull(SalmonPoolHop.open(level,center));
        for(int y=62;y<=66;y++) {
            obstacle=new BlockPos(16,y,-1);
            assertNull(SalmonPoolHop.open(level,body(62.25)),"shelf, solid wall or low ceiling at "+y);
        }
        obstacle=null;
        assertNull(SalmonPoolHop.open(level,body(62.05)),"too deep");
        assertNull(SalmonPoolHop.open(level,body(65.25)),"out of water");
        missing=1;
        reads=0;
        assertNull(SalmonPoolHop.open(level,center));
        assertEquals(0,reads);
    }

    @Test void aDisplacedOrUntickedFishDoesNotResumeAtTheWrongHeight() {
        var at=body(63.5).getBottomCenter();
        var hop=SalmonPoolHop.open(level,body(at.y));
        assertTrue(hop.inPool(at,14));
        assertEquals(RISE,hop.move(at.y,0,true,false));
        assertFalse(hop.inPool(at,16));
        assertFalse(hop.inPool(at.add(1.01,0,0),17));
        assertFalse(hop.inPool(at.add(0,8,0),18));
        assertFalse(hop.inPool(at.add(0,-.51,0),19));
    }

    @Test void interruptedRiseAndStalledFlightAreBounded() {
        var hop=SalmonPoolHop.open(level,body(63.5));
        assertEquals(RISE,hop.move(63.5,0,true,false));
        assertEquals(DONE,hop.move(63.65,.14,true,true));
        hop=SalmonPoolHop.open(level,body(64.7));
        assertEquals(LIFT,hop.move(64.7,0,true,false));
        assertEquals(DONE,hop.move(64.8,-.01,true,false));
        hop=SalmonPoolHop.open(level,body(64.7));
        assertEquals(LIFT,hop.move(64.7,0,true,false));
        assertEquals(DONE,hop.move(64.1,-.3,false,false),"water disappeared");
        hop=SalmonPoolHop.open(level,body(64.7));
        assertEquals(LIFT,hop.move(64.7,0,true,false));
        for(int i=1;i<SalmonPoolHop.LIMIT;i++) assertEquals(ARC,hop.move(65,.1,false,false));
        assertEquals(DONE,hop.move(65,.1,false,false));
    }

    /** Old HOLD applied the .7 station damper even on the way up. Include the eye buoyancy benefit. */
    static double oldPeak(double depth) {
        double y=TOP-depth,peak=y,v=0;
        for(int t=0;t<SalmonRunGoal.HOLD_MIN&&y<TOP;t++) {
            v=.7*v+(t==0?.34:0)+(y+.26<TOP?.005:0);
            y+=v;
            peak=Math.max(peak,y);
            v=v*SalmonSwim.F-.005;
        }
        return peak-TOP;
    }

    record Flight(double peak,int dryTicks,int ticks,double error) {}

    /** AbstractFish water move and drag, then ordinary airborne gravity and drag, without random AI input. */
    Flight trace(double depth,double eye) {
        double start=TOP-depth,y=start,peak=y,v=0;
        int dry=0,launches=0;
        var hop=SalmonPoolHop.open(level,body(start));
        assertNotNull(hop);
        for(int t=1;t<=SalmonPoolHop.LIMIT;t++) {
            assertTrue(hop.inPool(body(y).getBottomCenter(),t+15));
            boolean wet=y<TOP;
            var motion=hop.move(y,v,wet,false);
            switch(motion) {
                case RISE -> v=SalmonPoolHop.RISE;
                case LIFT -> {
                    assertNotNull(SalmonPoolHop.open(level,body(y)));
                    v=SalmonPoolHop.LIFT;
                    launches++;
                }
                case ARC -> {if(!wet) dry++;}
                case SETTLE -> v=hop.settle(y);
                case LAND -> {
                    assertEquals(1,launches);
                    return new Flight(peak-TOP,dry,t,Math.abs(y-start));
                }
                case DONE -> fail("aborted at "+t+" depth "+depth);
            }
            if(y+eye<TOP) v+=.005;
            y+=v;
            peak=Math.max(peak,y);
            v=wet?v*SalmonSwim.F-.005:(v-.08)*.98;
        }
        throw new AssertionError("timed out at "+depth);
    }

    @Test void deepHoldNowProducesOneVisibleArcAndReturnsToDepth() {
        assertTrue(oldPeak(1.6)<0);
        for(double eye:new double[]{.16,.26,.42}) for(int cm=5;cm<=270;cm+=5) {
            var flight=trace(cm*.01,eye);
            assertTrue(flight.peak>.3&&flight.peak<1.25);
            assertTrue(flight.dryTicks>=4);
            assertTrue(flight.error<=.05);
        }
    }
}
