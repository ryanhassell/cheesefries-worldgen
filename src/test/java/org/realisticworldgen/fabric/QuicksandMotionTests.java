package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.QuicksandBlock.*;

class QuicksandMotionTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void restAndMotionSinkMonotonicallyEvenAtTheBank() {
        for(boolean bank:new boolean[]{true,false}) {
            double idle=rate(0,false,false,bank);
            double walk=rate(.5,false,false,bank);
            assertTrue(0>idle&&idle>walk&&walk>rate(1,false,false,bank));
            assertEquals(-.024,rate(1,true,false,bank),1e-8);
            for(double speed:new double[]{idle,walk,-.024}) {
                for(double start:new double[]{.001,.0784,.15,.5,1,1.27}) {
                    double depth=start;
                    for(int i=0;i<220;i++) {
                        double dy=velocity(depth,speed,hold(1.62),bank);
                        assertTrue(dy<=0&&dy>=-.024);
                        depth-=dy;
                        assertTrue(depth<=1.27+1e-8);
                    }
                    assertEquals(1.27,depth,1e-8);
                }
            }
        }
    }

    @Test void spreadingFloatsUntilThereIsSupportToClimbOnto() {
        double depth=1.27;
        for(int i=0;i<120;i++) {
            double dy=velocity(depth,rate(0,true,false,false),hold(1.27));
            assertTrue(dy>=0&&dy<=.030);
            depth-=dy;
        }
        assertEquals(.15,depth,1e-8);
        assertEquals(0,velocity(.01,rate(0,true,true,false),hold(.4)));
        assertEquals(.15,hold(.2));
        for(int i=0;i<12&&depth>=0;i++) {
            double dy=velocity(depth,rate(0,true,false,true),hold(1.27),true);
            assertTrue(dy>.003&&dy<=.030);
            depth-=dy;
        }
        assertTrue(depth<0&&depth>=-.00501);
    }

    @Test void deepFallOrPoseChangeNeverTriggersAnotherLunge() {
        for(double from:new double[]{1.27,1.60,2.5}) {
            double depth=from;
            for(int i=0;i<100;i++) {
                double dy=velocity(depth,-SINK_IDLE,hold(1.27));
                assertTrue(dy>=0&&dy<=.030&&dy<LUNGE);
                depth-=dy;
            }
            assertEquals(.92,depth,1e-8);
        }
    }
}
