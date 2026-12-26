package org.realisticworldgen.client.clouds.gpu;

import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline.Pending;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class BackgroundPipelineTests {
    private final Thread render = Thread.currentThread();
    private final List<CompletableFuture<Pending>> jobs = new ArrayList<>();
    private final BackgroundPipeline pipeline = new BackgroundPipeline("Test march", worker -> {
        assertSame(render, Thread.currentThread());
        var job = new CompletableFuture<Pending>();
        jobs.add(job);
        return job;
    });

    private final class Result implements CompiledRenderPipeline {
        private int closes;
        public boolean isClosed() { return closes > 0; }
        public void close() {
            assertSame(render, Thread.currentThread());
            closes++;
        }
    }

    @Test void workerCompilesButRenderThreadFinishesAndCloses() throws Exception {
        var release = new CountDownLatch(1);
        var done = new CompletableFuture<Thread>();
        var result = new Result();
        var background = new BackgroundPipeline("Test march", worker -> CompletableFuture.supplyAsync(() -> {
            done.complete(Thread.currentThread());
            try {
                if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("frame waited on the worker");
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            return () -> {
                assertSame(render, Thread.currentThread());
                return result;
            };
        }, worker));
        try {
            assertNull(background.get());
            assertNotSame(render, done.get(5, TimeUnit.SECONDS));
            assertNull(background.get());
            assertTrue(background.compiling());
        } finally {
            release.countDown();
            background.stop();
        }
        assertEquals(1, result.closes);
        assertFalse(background.compiling());
        assertNull(background.get());
    }

    @Test void replacingAPipelineKeepsTheLastGoodOneAndSkipsObsoletePacks() {
        var old = new Result();
        var obsolete = new Result();
        var latest = new Result();
        assertNull(pipeline.get());
        jobs.getFirst().complete(() -> old);
        assertSame(old, pipeline.get());

        pipeline.reload();
        assertSame(old, pipeline.get());
        pipeline.reload();
        pipeline.reload();
        assertSame(old, pipeline.get());
        assertEquals(2, jobs.size());
        jobs.getLast().complete(() -> obsolete);
        assertSame(old, pipeline.get());
        assertEquals(1, obsolete.closes);
        assertFalse(old.isClosed());
        assertEquals(3, jobs.size());

        jobs.getLast().complete(() -> latest);
        assertSame(latest, pipeline.get());
        assertEquals(1, old.closes);
        pipeline.stop();
        pipeline.stop();
        assertEquals(1, latest.closes);
    }

    @Test void failuresStayQuietUntilRetryOrReloadAndNeverDisplaceAWorkingShader() {
        assertNull(pipeline.get());
        jobs.getFirst().complete(Pending.NULL);
        assertNull(pipeline.get());
        assertFalse(pipeline.compiling());
        assertNull(pipeline.get());
        assertEquals(1, jobs.size());

        pipeline.retry();
        assertNull(pipeline.get());
        var working = new Result();
        jobs.getLast().complete(() -> working);
        assertSame(working, pipeline.get());
        pipeline.reload();
        assertSame(working, pipeline.get());
        jobs.getLast().completeExceptionally(new IllegalStateException("broken shader"));
        assertSame(working, pipeline.get());
        assertFalse(pipeline.compiling());
        assertEquals(3, jobs.size());
        pipeline.reload();
        assertSame(working, pipeline.get());
        jobs.getLast().complete(() -> { throw new IllegalStateException("link failure"); });
        assertSame(working, pipeline.get());
        assertFalse(working.isClosed());
        pipeline.stop();
        assertEquals(1, working.closes);
    }

    @Test void missingPackFilesDoNotTriggerAReadOnEveryFrame() {
        var reads = new AtomicInteger();
        var missing = new BackgroundPipeline("Missing shader", worker -> {
            reads.incrementAndGet();
            throw new java.io.IOException("missing file");
        });
        assertNull(missing.get());
        assertFalse(missing.compiling());
        assertNull(missing.get());
        assertEquals(1, reads.get());
        missing.reload();
        assertNull(missing.get());
        assertEquals(2, reads.get());
        missing.stop();
    }

    @Test void shutdownDrainsBothVersionsWithoutStartingAnotherCompileEvenIfInterrupted() {
        var active = new Result();
        var inFlight = new Result();
        assertNull(pipeline.get());
        jobs.getFirst().complete(() -> active);
        assertSame(active, pipeline.get());
        pipeline.reload();
        assertSame(active, pipeline.get());
        pipeline.reload();
        Thread.ofPlatform().daemon().start(() -> jobs.getLast().complete(() -> inFlight));
        render.interrupt();
        try {
            pipeline.stop();
            assertTrue(render.isInterrupted());
        } finally {
            Thread.interrupted();
        }
        pipeline.reload();
        pipeline.retry();
        assertNull(pipeline.get());
        assertFalse(pipeline.compiling());
        assertEquals(2, jobs.size());
        assertEquals(1, active.closes);
        assertEquals(1, inFlight.closes);
    }
}
