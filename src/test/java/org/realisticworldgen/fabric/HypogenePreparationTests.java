package org.realisticworldgen.fabric;

import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HypogenePreparationTests {
    @Test void requiresDemandAndReadyLandformsInEitherOrder() {
        for(boolean readyFirst:new boolean[]{false,true}) {
            var ready=new CompletableFuture<Void>();
            var jobs=new ArrayDeque<Runnable>();
            var calls=new AtomicInteger();
            var plan=new PlanetChunkGenerator.HypogenePreparation(ready,calls::incrementAndGet,jobs::addLast);
            if(readyFirst)ready.complete(null);
            assertTrue(jobs.isEmpty());
            for(int i=0;i<2401;i++)plan.request();
            assertEquals(readyFirst?1:0,jobs.size());
            ready.complete(null);
            assertEquals(1,jobs.size());
            assertEquals(0,calls.get());
            jobs.removeFirst().run();
            assertEquals(1,calls.get());
            plan.request();
            assertTrue(jobs.isEmpty());
        }
    }

    @Test void aLaterRuntimeCannotConsumeAnEarlierRequest() {
        var jobs=new ArrayDeque<Runnable>();
        var slow=new CompletableFuture<Void>();
        var calls=new StringBuilder();
        new PlanetChunkGenerator.HypogenePreparation(slow,()->calls.append('a'),jobs::addLast).request();
        new PlanetChunkGenerator.HypogenePreparation(CompletableFuture.completedFuture(null),
                ()->calls.append('b'),jobs::addLast).request();
        jobs.removeFirst().run();
        assertEquals("b",calls.toString());
        slow.complete(null);
        jobs.removeFirst().run();
        assertEquals("ba",calls.toString());
    }

    @Test void backgroundFailureCannotFailTheLandformFuture() {
        var jobs=new ArrayDeque<Runnable>();
        var landforms=CompletableFuture.<Void>completedFuture(null);
        var calls=new AtomicInteger();
        var plan=new PlanetChunkGenerator.HypogenePreparation(landforms,()->{
            calls.incrementAndGet();
            throw new IllegalStateException("test preparation failure");
        },jobs::addLast);
        plan.request();
        assertDoesNotThrow(()->{jobs.removeFirst().run();});
        assertEquals(1,calls.get());
        assertFalse(landforms.isCompletedExceptionally());
        plan.request();
        assertTrue(jobs.isEmpty());
    }
}
