package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SaltWaterLiftTests {
    // Entity equality uses the network ID. Client and server bodies can compare equal.
    private record Body(int id) {}

    @Test void columnAndLayerBoundariesCannotReverseADive() {
        var lift=new SaltWaterBlock.Lift<Body>();
        for(int contacts:new int[]{1,2,4,8,12}) {
            var body=new Body(contacts);
            double y=-.08;
            for(int i=0;i<contacts;i++) y=lift.velocity(body,500,y);
            assertEquals(-.068,y,1e-12);
            assertEquals(-.056,lift.velocity(body,501,y),1e-12);
        }
    }

    @Test void equalIdsAreIndependentAndInterleavedVisitsStayDeduplicated() {
        var lift=new SaltWaterBlock.Lift<Body>();
        var client=new Body(7);
        var server=new Body(7);
        assertEquals(.012,lift.velocity(client,500,0),1e-12);
        assertEquals(.012,lift.velocity(server,500,0),1e-12);
        assertEquals(.012,lift.velocity(client,500,.012),1e-12);
        assertEquals(.012,lift.velocity(server,500,.012),1e-12);
    }

    @Test void liftIsCappedWithoutSlowingFasterAscent() {
        var lift=new SaltWaterBlock.Lift<Body>();
        var body=new Body(1);
        assertEquals(.045,lift.velocity(body,0,.04),1e-12);
        assertEquals(.06,lift.velocity(body,1,.06),1e-12);
    }
}
