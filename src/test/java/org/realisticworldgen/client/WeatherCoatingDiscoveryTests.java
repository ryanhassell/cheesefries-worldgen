package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.WeatherSurfaceCoatingRenderer.Discovery;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class WeatherCoatingDiscoveryTests {
    private static long key(int x,int z) { return ((long)x<<32) ^ (z&0xffffffffL); }

    private static Set<Long> frame(Discovery scan,int x,int z,int r) {
        int count=scan.prepare(x,z,r);
        assertEquals(Math.min(256,(2*r+1)*(2*r+1)),count);
        var seen=new HashSet<Long>();
        for(int i=0;i<count;i++) {
            long pos=scan.key(i);
            assertTrue(Math.abs((int)(pos>>32)-x)<=r && Math.abs((int)pos-z)<=r);
            assertTrue(seen.add(pos),"duplicate chunk lookup");
        }
        return seen;
    }

    @Test void travellingEastFindsNewCoatingEvenAfterItFallsBehindTheCamera() {
        var scan=new Discovery();
        int last=0;
        for(int f=1;f<=144;f++) {
            int x=(f-1)/6;
            var seen=frame(scan,x,0,24);
            if((f-1)%6==0)assertEquals(key(x,0),scan.key(0));
            if(seen.contains(key(12,20)))last=f;
            assertTrue(f-last<10,"target missed a full sweep");
        }
        assertTrue(last>78,"no rear discovery after passing X=12");
    }

    @Test void alternatingCentresCoverEverySharedChunkInEachSweep() {
        var scan=new Discovery();
        for(int sweep=0;sweep<3;sweep++) {
            var seen=new HashSet<Long>();
            for(int f=0;f<10;f++)seen.addAll(frame(scan,f%2,0,24));
            for(int x=-23;x<=24;x++)for(int z=-24;z<=24;z++)
                assertTrue(seen.contains(key(x,z)),"skipped overlap at "+x+","+z);
        }
    }

    @Test void repeatedOverlappingJumpsKeepTheLandingRingsAndFinishTheSharedStrip() {
        for(int dwell:new int[]{1,6}) {
            var scan=new Discovery();
            var seen=new HashSet<Long>();
            // Even with 225 landing checks per jump there are 31 slots for the 2401-slot sweep.
            for(int f=0;f<78;f++) {
                int x=(f/dwell)%2*25;
                var visits=frame(scan,x,0,24);
                if(f%dwell==0) {
                    assertEquals(key(x,0),scan.key(0));
                    for(int a=x-7;a<=x+7;a++)for(int z=-7;z<=7;z++)
                        assertTrue(visits.contains(key(a,z)));
                }
                seen.addAll(visits);
            }
            for(int x=1;x<=24;x++)for(int z=-24;z<=24;z++)
                assertTrue(seen.contains(key(x,z)),"missed the shared strip at "+x+","+z);
        }
    }

    @Test void jumpResizeAndWorldSwitchStartAtDestinationWithoutOldCoordinates() {
        var scan=new Discovery();
        frame(scan,0,0,24);
        var jumped=frame(scan,-100,200,24);
        assertEquals(key(-100,200),scan.key(0));
        for(int dx=-7;dx<=7;dx++)for(int dz=-7;dz<=7;dz++)
            assertTrue(jumped.contains(key(-100+dx,200+dz)));
        assertEquals(169,frame(scan,-100,200,6).size());
        assertEquals(169,frame(scan,-101,199,6).size());
        var expanded=frame(scan,-101,199,24);
        assertEquals(key(-101,199),scan.key(0));
        var all=new HashSet<>(expanded);
        for(int f=1;f<10;f++)all.addAll(frame(scan,-101,199,24));
        assertEquals(49*49,all.size());
        scan.clear();
        assertEquals(expanded,frame(scan,-101,199,24));
    }
}
