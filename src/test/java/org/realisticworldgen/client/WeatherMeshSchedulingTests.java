package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class WeatherMeshSchedulingTests {
    private static ProgressiveMeshCache<Integer, Integer> chunk(int count) {
        return new ProgressiveMeshCache<>(IntStream.range(0, count).boxed().toList());
    }

    private static ProgressiveMeshCache.ChunkQueue<ProgressiveMeshCache<Integer, Integer>,
            ProgressiveMeshCache<Integer, Integer>> queue() {
        return new ProgressiveMeshCache.ChunkQueue<>(cache -> cache, ProgressiveMeshCache::complete);
    }

    @Test void fifthChunkGetsASecondFrameTurnEvenBehindMissingHosts() {
        for (boolean missing : List.of(false, true)) {
            int count = missing ? 16 : 256;
            var fifth = chunk(1);
            var nearest = List.of(chunk(count), chunk(count), chunk(count), chunk(count), fifth);
            var builds = queue();
            for (int frame = 1; frame <= 2; frame++) {
                int[] attempts = {0};
                builds.advanceChunks(nearest, 64, 16, (cache, limit) -> {
                    assertTrue(limit > 0 && limit <= 16);
                    int used = cache.advance(limit, key -> missing && cache != fifth ? null : key);
                    attempts[0] += used;
                    return used;
                });
                assertEquals(64, attempts[0]);
                assertEquals(frame == 2, fifth.complete());
                assertSame(fifth, nearest.getLast());
            }
            if (missing) assertEquals(0, nearest.getFirst().completed());
        }
    }

    @Test void repeatedMissesYieldToOtherKeysAndRecoverWithoutARevision() {
        var cache = chunk(3);
        assertEquals(3, cache.advance(3, key -> key == 2 ? key : null));
        assertEquals(2, cache.advance(3, key -> key == 1 ? key : null));
        cache.invalidate(2);
        assertNull(cache.value(2));
        assertEquals(1, cache.advance(3, key -> { assertEquals(2, key); return key; }));
        assertEquals(0, cache.advance(3, key -> fail("Deferred miss consumed an attempt")));
        assertEquals(1, cache.advance(3, key -> key));
        assertTrue(cache.complete());
        cache.invalidate(0);
        assertEquals(1, cache.advance(1, key -> key));
        assertTrue(cache.complete());
    }

    @Test void coatingResumesAfterTheBusyChunkEvenWithAWarmPrefix() {
        var warm = chunk(1);
        warm.advance(1, key -> key);
        var busy = chunk(128);
        var last = chunk(1);
        var nearest = List.of(warm, warm, busy, last);
        var builds = queue();
        builds.advanceChunks(nearest, 64, 64,
                (cache, limit) -> cache.advance(limit, key -> key));
        assertEquals(64, busy.completed());
        assertFalse(last.complete());
        builds.advanceChunks(nearest, 64, 64,
                (cache, limit) -> cache.advance(limit, key -> key));
        assertTrue(last.complete());
        assertEquals(127, busy.completed());
        builds.advanceChunks(List.of(), 64, 64,
                (cache, limit) -> fail("Empty view"));
    }

    private record Pos(int x, int z) {}

    // Same 24 covered owners, in the logged renderer's ring order on either side of x=16.
    private static List<Pos> view(int center) {
        var result = new ArrayList<Pos>();
        for (int r = 0; r <= 3; r++) for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
            if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
            int x = center + dx;
            if (Math.abs(x) <= 2 && Math.abs(dz) <= 2 && !(x == -2 && dz == -2)) result.add(new Pos(x, dz));
        }
        return List.copyOf(result);
    }

    @Test void cameraCrossingsCannotSkipAValidHostBehindBusyOrFailedChunks() {
        var target = new Pos(2, -1);
        var views = List.of(view(0), view(1));
        assertEquals(14, views.get(0).indexOf(target));
        assertEquals(3, views.get(1).indexOf(target));
        for (boolean missing : List.of(false, true)) for (int start : List.of(0, 1)) {
            var caches = new HashMap<Pos, ProgressiveMeshCache<Integer, Integer>>();
            for (var pos : views.getFirst()) caches.put(pos, chunk(pos.equals(target) ? 1 : missing ? 48 : 256));
            var builds = new ProgressiveMeshCache.ChunkQueue<Pos, Pos>(pos -> pos, pos -> caches.get(pos).complete());
            var served = new HashSet<Pos>();
            for (int frame = 0; frame < 6; frame++) {
                var order = views.get((start + frame / 3) % 2);
                int[] attempts = {0};
                var visited = new HashSet<Pos>();
                builds.advanceChunks(order, 64, 16, (pos, limit) -> {
                    assertTrue(visited.add(pos));
                    served.add(pos);
                    int used = caches.get(pos).advance(limit, key -> !missing || pos.equals(target) ? key : null);
                    assertTrue(used <= 16);
                    attempts[0] += used;
                    return used;
                });
                assertTrue(attempts[0] <= 64);
                if (frame == (start == 0 ? 3 : 0)) assertTrue(caches.get(target).complete());
            }
            assertEquals(24, served.size());
        }
    }

    @Test void revisionsKeepTheirTurnWhileDeparturesAndReplacementsLoseIt() {
        record Work(int owner, int revision) {}
        var builds = new ProgressiveMeshCache.ChunkQueue<Integer, Work>(Work::owner, work -> false);
        var order = new ArrayList<Work>();
        var first = new Work(1, 0);
        builds.advanceChunks(List.of(first, new Work(2, 0), new Work(3, 0)), 1, 1,
                (work, limit) -> { order.add(work); return 1; });
        var updated = new Work(3, 1);
        var replacement = new Work(4, 0);
        builds.advanceChunks(List.of(replacement, first, updated), 3, 1,
                (work, limit) -> { order.add(work); return 1; });
        assertEquals(List.of(first, updated, first, replacement), order);
        builds.clear();
        builds.advanceChunks(List.of(first, updated), 1, 1,
                (work, limit) -> { assertSame(first, work); return 1; });
    }

    @Test void faceLimitCannotExitTheRetentionOrBuildWalk() throws IOException {
        // Inspect the real renderer without a level or graphics device.
        try (var in = WeatherLoggedCoverRenderer.class.getResourceAsStream("WeatherLoggedCoverRenderer.class")) {
            assertNotNull(in);
            var submit = ClassFile.of().parse(in.readAllBytes()).methods().stream()
                    .filter(method -> method.methodName().equalsString("submit")).findFirst().orElseThrow();
            var calls = new ArrayList<String>();
            for (var op : submit.code().orElseThrow()) {
                if (op instanceof InvokeInstruction call) calls.add(call.name().stringValue());
            }
            assertTrue(calls.contains("removeIf"));
            assertTrue(calls.indexOf("removeIf") < calls.indexOf("advanceChunks"));
            assertTrue(calls.indexOf("advanceChunks") < calls.indexOf("isVisible"));
        }
    }
}
