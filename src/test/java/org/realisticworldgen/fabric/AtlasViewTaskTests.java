package org.realisticworldgen.fabric;

import java.util.List;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.AtlasReveal;
import org.realisticworldgen.atlas.AtlasSample;
import org.realisticworldgen.atlas.AtlasStore;

import static org.junit.jupiter.api.Assertions.*;

class AtlasViewTaskTests {
    private static AtlasSample sample(int x,int z) {
        return new AtlasSample(x,z,64,63,0,0,"minecraft:plains",0,0,0,0,0,0,0,0,0,0,0);
    }

    @Test void changingCentreDuringRevealStopsBeforeNextSampleAndPublishesNothing() {
        var task=new AtlasService.ViewTask(31);
        var calls=new AtomicInteger();
        try(var pool=new ForkJoinPool(1)) {
            var result=pool.submit(()->task.window(List.of(),AtlasReveal.everything(),1024,4,0,0,(x,z)->{
                if(calls.incrementAndGet()==17) task.cancel();
                return sample(x,z);
            })).join();
            assertNull(result);
        }
        assertEquals(17,calls.get());
    }

    @Test void staleQueuedAndLastSampleWindowsAreBothDiscarded() {
        var queued=new AtlasService.ViewTask(31);
        queued.cancel();
        assertNull(queued.window(List.of(),AtlasReveal.everything(),1024,4,0,0,(x,z)->fail("stale")));
        var last=new AtlasService.ViewTask(32);
        var grant=new AtlasReveal();
        grant.add(new AtlasReveal.Region(0,0,0,0));
        assertNull(last.window(List.of(),grant,1024,0,0,0,(x,z)->{
            last.cancel();
            return sample(x,z);
        }));
    }

    @Test void currentViewKeepsExactCellsAndExplorationBoundaries() {
        var grant=new AtlasReveal();
        grant.add(new AtlasReveal.Region(-12,-4,25,27));
        var recorded=List.of(new AtlasStore.Cell(sample(-1,-1),1));
        var current=new AtlasService.ViewTask(32);
        assertSame(recorded,current.window(recorded,new AtlasReveal(),1024,0,0,0,(x,z)->fail("private")));
        try(var pool=new ForkJoinPool(1)) {
            for(var access:List.of(grant,AtlasReveal.everything())) {
                var expected=pool.submit(()->AtlasReveal.window(recorded,access,1024,0,64,-64,
                        AtlasViewTaskTests::sample)).join();
                var actual=pool.submit(()->current.window(recorded,access,1024,0,64,-64,
                        AtlasViewTaskTests::sample)).join();
                assertEquals(expected,actual);
            }
        }
    }

    @Test void actualSamplingFailureStillPropagates() {
        var grant=new AtlasReveal();
        grant.add(new AtlasReveal.Region(0,0,0,0));
        assertThrows(IllegalStateException.class,()->new AtlasService.ViewTask(33)
                .window(List.of(),grant,1024,0,0,0,(x,z)->{throw new IllegalStateException("model");}));
    }
}
