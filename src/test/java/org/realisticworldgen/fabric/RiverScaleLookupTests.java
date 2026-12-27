package org.realisticworldgen.fabric;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.RiverCurrentPackets.*;

class RiverScaleLookupTests {
    @Test void singleAndBatchedHitsKeepInterleavedScalesEvenAcrossAPondHole() {
        Object level=new Object();
        var samples=new ArrayList<Sample>();
        for(int i=0;i<256;i++)
            samples.add(new Sample(i,.6f,-.8f,.105f,60,62,238,1000+(i/2)%32));
        var hit=new Hit(key(0,0),0,0,samples);
        var next=new Hit(key(1,0),1,0,samples);
        try {
            StandingWater.add(level,new long[]{BlockPos.asLong(2,59,0)});
            for(var hits:List.of(List.of(hit),List.of(hit,next))) {
                var seen=new HashMap<Long,Map<Long,Double>>();
                for(int i=0;i<16;i++)seen.put(key(-i-1,0),Map.of(1000L+i,.25+i*.01));
                var calls=new AtomicInteger();
                var packets=replacements(level,hits,seen,k->{
                    assertTrue(k>=1016&&k<1032);
                    calls.incrementAndGet();
                    return 1.5;
                });
                assertEquals(16,calls.get());
                assertEquals(hits.size(),packets.size());
                for(var p:packets) {
                    assertEquals(p.x()==0?255:256,p.columns().size());
                    assertEquals(32,seen.get(key(p.x(),0)).size());
                    for(var c:p.columns()) {
                        int i=(c.local()/2)%32;
                        assertEquals(encode(samples.get(c.local()),i<16?.25+i*.01:1.5),c);
                    }
                }
            }
        } finally {
            StandingWater.clear(level);
            StandingWater.drainChanges(level);
        }
    }
}
