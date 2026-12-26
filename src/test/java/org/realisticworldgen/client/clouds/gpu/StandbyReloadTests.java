package org.realisticworldgen.client.clouds.gpu;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import org.junit.jupiter.api.Test;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.client.clouds.gpu.CloudPipelines.*;

final class StandbyReloadTests {
    private static final List<RenderPipeline> SIBLINGS = List.of(COMPOSITE, MESH_OPAQUE, MESH_EDGE,
            MESH_RIM, MESH_RIM_LAYER, GROWTH_CAPTURE, GROWTH_BLEND);

    private static final class Handle implements CompiledRenderPipeline {
        boolean closed;
        public boolean isClosed() { return closed; }
        public void close() { assertFalse(closed); closed = true; }
    }

    private final StandbyHandles cache = new StandbyHandles();
    private final Map<RenderPipeline, Handle> originals = new IdentityHashMap<>();

    private void warm() {
        for (var pipeline : SIBLINGS) {
            var handle = new Handle();
            originals.put(pipeline, handle);
            cache.remember(pipeline, handle);
        }
    }

    @Test void warmFallbacksRemainUsableDuringEitherJob() {
        warm();
        assertFalse(cache.needsWork(Set.of()));
        for (var sibling : SIBLINGS) {
            assertFalse(cache.blocked(sibling, true, false, Set.of()));
            assertFalse(cache.blocked(sibling, false, true, Set.of()));
        }
        assertFalse(cache.blocked(MARCH_REFERENCE, true, false, Set.of()));
        assertFalse(cache.blocked(MARCH, false, true, Set.of()));
    }

    @Test void swappedCacheDefersOnlyUntilOutstandingWorkFinishes() {
        warm();
        for (var original : originals.values()) original.close();
        for (var sibling : SIBLINGS) {
            assertTrue(cache.blocked(sibling, true, false, Set.of()));
            assertTrue(cache.blocked(sibling, false, true, Set.of()));
            assertFalse(cache.blocked(sibling, false, false, Set.of()));
        }
        assertTrue(cache.blocked(MARCH_REFERENCE, true, false, Set.of()));
        assertTrue(cache.blocked(MARCH, false, true, Set.of()));
        assertFalse(cache.blocked(MARCH, true, false, Set.of()));
        assertFalse(cache.blocked(MARCH_REFERENCE, false, true, Set.of()));
    }

    @Test void explicitRetryCannotOverlapItsFirstMiss() {
        warm();
        cache.remember(MESH_RIM_LAYER, null);
        var failed = Set.of(MESH_RIM_LAYER);
        assertFalse(cache.needsWork(failed));
        assertFalse(cache.blocked(MESH_RIM_LAYER, true, false, failed));
        assertTrue(cache.blocked(MESH_RIM_LAYER, true, false, Set.of()));
        assertFalse(cache.blocked(MESH_EDGE, true, false, Set.of()));
        assertFalse(cache.blocked(MESH_RIM_LAYER, false, false, Set.of()));
    }

    @Test void borrowingNeverTakesOwnership() {
        warm();
        assertFalse(cache.empty());
        cache.clear();
        assertTrue(cache.empty());
        for (var original : originals.values()) assertFalse(original.isClosed());
    }
}
