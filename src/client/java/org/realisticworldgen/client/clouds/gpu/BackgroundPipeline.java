package org.realisticworldgen.client.clouds.gpu;

import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline.Pending;
import org.realisticworldgen.fabric.RealisticWorldgen;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * One privately owned pipeline. As in ShaderManager, compile on a worker and finish on the render thread.
 * Vulkan creates the pipeline on the worker. OpenGL links the program in finishCompile with its context current.
 * All state below belongs to the render thread.
 */
final class BackgroundPipeline {
    /** Snapshot the pack files on the render thread and submit compilation to the given worker. */
    interface Job {
        CompletableFuture<Pending> start(Executor worker) throws Exception;
    }

    private final String name;
    private final Job job;
    private CompiledRenderPipeline ready;
    private CompletableFuture<Pending> running;
    private boolean failed, stale, stopped;

    BackgroundPipeline(String name, Job job) {
        this.name = name;
        this.job = job;
    }

    /** Poll without waiting. Keep drawing with the previous pipeline throughout a resource reload. */
    CompiledRenderPipeline get() {
        if (stopped) return null;
        poll();
        if (running == null && !failed && (ready == null || stale)) {
            stale = false;
            try {
                long begin = System.nanoTime();
                running = job.start(task -> Thread.ofPlatform().daemon().name(name + " compile").start(task))
                        .whenComplete((pending, error) -> RealisticWorldgen.LOGGER.info(
                                "{} background compile took {} ms", name, (System.nanoTime() - begin) / 1_000_000));
            } catch (Exception e) {
                failed = true;
                RealisticWorldgen.LOGGER.error("{} could not start compiling", name, e);
            }
        }
        return ready;
    }

    void poll() {
        if (running != null && running.isDone()) collect();
    }

    boolean compiling() {
        return running != null;
    }

    void retry() {
        if (failed) reload();
    }

    /** Coalesce repeated reloads. Only compile a new version if this pipeline is requested again. */
    void reload() {
        failed = false;
        stale = true;
    }

    /** The worker can still be inside the graphics driver. Only game exit may wait for it, before device teardown. */
    void stop() {
        stopped = true;
        if (running != null) collect();
        release(ready);
        ready = null;
    }

    private void collect() {
        var done = running;
        running = null;
        CompiledRenderPipeline made;
        try {
            // join is only called on a completed future or at shutdown. Interruption must not race device destruction.
            made = done.join().finishCompile();
        } catch (RuntimeException e) {
            failed = !stale;
            RealisticWorldgen.LOGGER.error("{} could not be compiled", name, e);
            return;
        }
        if (stale || stopped) {
            // A Vulkan Pending already owns GPU resources even if we no longer need this version.
            release(made);
        } else if (made == null) {
            failed = true;
            RealisticWorldgen.LOGGER.warn("{} failed to compile", name);
        } else {
            release(ready);
            ready = made;
        }
    }

    private void release(CompiledRenderPipeline pipeline) {
        if (pipeline == null) return;
        try {
            pipeline.close();
        } catch (RuntimeException e) {
            RealisticWorldgen.LOGGER.warn("{} could not be closed", name, e);
        }
    }
}
