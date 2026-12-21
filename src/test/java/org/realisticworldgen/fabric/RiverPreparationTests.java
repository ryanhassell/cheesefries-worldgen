package org.realisticworldgen.fabric;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RiverPreparationTests {
    @Test void waitsForLandformsAndRunsOnceOffTheLoadingThread() throws Exception {
        for(boolean ready:new boolean[]{true,false}) {
            var landforms=new CompletableFuture<Void>();
            if(ready) landforms.complete(null);
            var thread=new AtomicReference<Thread>();
            var calls=new AtomicInteger();
            var result=RealisticWorldgen.prepareRiverTypes(landforms,()->{
                thread.set(Thread.currentThread());
                calls.incrementAndGet();
            });
            if(!ready) {
                assertFalse(result.isDone());
                assertEquals(0,calls.get());
            }
            landforms.complete(null);
            result.get(5,TimeUnit.SECONDS);
            assertNotSame(Thread.currentThread(),thread.get());
            assertEquals(1,calls.get());
        }
    }

    @Test void aFailedPreparationLeavesTheLandformFutureAlone() {
        var ready=CompletableFuture.<Void>completedFuture(null);
        var failure=new IllegalStateException("classification");
        var result=RealisticWorldgen.prepareRiverTypes(ready,()->{throw failure;});
        assertSame(failure,assertThrows(java.util.concurrent.CompletionException.class,result::join).getCause());
        assertFalse(ready.isCompletedExceptionally());
        var calls=new AtomicInteger();
        var unavailable=CompletableFuture.<Void>failedFuture(failure);
        assertTrue(RealisticWorldgen.prepareRiverTypes(unavailable,calls::incrementAndGet).isCompletedExceptionally());
        assertEquals(0,calls.get());
    }
}
