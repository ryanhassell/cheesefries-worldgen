package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WaterReachTests {
    @Test void distantPlacementKeepsTheSameBearingAndQuietNearField() {
        var s=new Air.State();
        s.x=-93.5;s.y=79;s.z=112.25;
        for(double reach:new double[]{16.01,18.2,22.4,32,64}) {
            double previous=0;
            for(int i=1;i<reach*64;i++) {
                double d=i/64.;
                var source=new WaterVoices.Source("surf","water.surf.break",
                        s.x-d/3,s.y-2*d/3,s.z+2*d/3,.4F,.92F,reach);
                var p=source.placed(s);
                double at=s.distance(p.x(),p.y(),p.z());
                if(d<=12) assertSame(source,p);
                assertEquals(-1./3,(p.x()-s.x)/at,1e-10);
                assertEquals(-2./3,(p.y()-s.y)/at,1e-10);
                assertEquals(2./3,(p.z()-s.z)/at,1e-10);
                assertTrue(at>previous&&at<16&&at-previous<=1./64+1e-10);
                assertEquals(source.volume(),p.volume());
                assertEquals(source.pitch(),p.pitch());
                previous=at;
            }
            assertTrue(previous>15.98);
        }
    }

    @Test void shortFallsAndRapidProxiesAreUntouched() {
        var s=new Air.State();
        var shortFall=new WaterVoices.Source("fall@a","water.fall.rush",13,0,0,.5F,1,14);
        var proxy=new WaterVoices.Source("rapid","water.rapid.distant",6,0,0,.35F,.8F);
        assertSame(shortFall,shortFall.placed(s));
        assertSame(proxy,proxy.placed(s));
    }
}
