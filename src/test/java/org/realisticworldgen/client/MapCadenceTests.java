package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.MapFramePolicy.RotationPace;

import static org.junit.jupiter.api.Assertions.*;

class MapCadenceTests {
    private static final long MS=1_000_000L;

    private static RotationPace warm() {
        var p=new RotationPace();
        for(int i=0;i<8;i++) p.record(35*MS,MS);
        return p;
    }

    @Test void aNonIntegralFrameRateDoesNotPermanentlyLoseARefreshPerTurn() {
        var p=warm();
        long last=0;
        int count=0;
        p.submitted(true,0);
        for(int i=1;i<=390;i++) {
            long now=i*1_000_000_000L/65;
            if(now-last<p.delay()) continue;
            assertTrue(now-last>=43_750_000L);
            p.record(35*MS,MS);
            p.submitted(true,now-last);
            last=now;
            count++;
        }
        // A fresh 50 ms wait at each poll gives only 97 submissions in six seconds.
        assertTrue(count>=108&&count<=120,"turns="+count);
    }

    @Test void idlePausesAndIncompatibleViewsNeverFundABurst() {
        var p=warm();
        p.submitted(true,0);
        p.submitted(true,61*MS);
        assertEquals(43_750_000L,p.delay());
        p.submitted(true,500*MS);
        assertEquals(50*MS,p.delay());
        p.submitted(false,61*MS);
        p.submitted(true,61*MS);
        assertEquals(50*MS,p.delay());
        p.submitted(true,61*MS);
        assertTrue(p.delay()<p.period());
    }

    @Test void uploadAndWorkerCostsFenceOffCatchUp() {
        var p=warm();
        p.submitted(true,0);
        p.submitted(true,61*MS);
        p.record(35*MS,2_400_000L);
        assertEquals(48*MS,p.delay());
        p.record(35*MS,3*MS);
        assertEquals(50*MS,p.delay());
        for(long cost:new long[]{40,42,61,85}) {
            p.record(cost*MS,MS);
            p.submitted(true,61*MS);
            assertEquals(50*MS,p.delay());
        }
        for(int i=0;i<10;i++) {
            p.record(12*MS,MS);
            p.submitted(true,48*MS);
            assertTrue(p.delay()>=33*MS);
        }
        assertEquals(33*MS,p.delay());
    }
}
