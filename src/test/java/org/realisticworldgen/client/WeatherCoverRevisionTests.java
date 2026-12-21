package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.WeatherLoggedCoverRenderer.GeometryKey;
import org.realisticworldgen.fabric.WeatherLoggedCoverData.Kind;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WeatherCoverRevisionTests {
    @Test void submittedCoverReusesFinishedGeometryAcrossRevisions() throws IOException {
        // Check the client caller without starting a level or a rendering device.
        try (var in = WeatherLoggedCoverRenderer.class.getResourceAsStream("WeatherLoggedCoverRenderer.class")) {
            assertNotNull(in);
            for (var method : ClassFile.of().parse(in.readAllBytes()).methods()) {
                if (!method.methodName().equalsString("submit")) continue;
                for (var op : method.code().orElseThrow()) {
                    if (op instanceof InvokeInstruction call && call.name().equalsString("reconcile")
                            && call.owner().asInternalName().equals(ProgressiveMeshCache.class.getName().replace('.', '/')))
                        return;
                }
            }
        }
        fail("A single layer change must not restart a chunk's cover mesh");
    }

    @Test void replacementDropsOldCoatingAndGuardIndicesBeforeTheFirstPartialFrame() {
        long key = -17L;
        var far = new HashMap<Long, List<Integer>>();
        far.put(key, List.of(65)); // Old neighbor referenced the 66th entry.
        far.put(key + 1, List.of(0));
        var keys = new ArrayList<Integer>();
        for (int i = 0; i < 65; i++) keys.add(i);
        // A new LevelChunk at the same coordinates cannot inherit any exact mesh.
        ProgressiveMeshCache<Integer, Integer> fresh =
                WeatherSurfaceCoatingRenderer.refreshMeshes(key, far, null, keys);
        assertEquals(64, fresh.advance(64, i -> i));
        assertFalse(fresh.complete());
        assertFalse(far.containsKey(key));
        assertEquals(List.of(0), far.get(key + 1));
        assertEquals(1, fresh.advance(64, i -> i));
        assertTrue(fresh.complete());

        far.put(key, List.of(64));
        assertSame(fresh, WeatherSurfaceCoatingRenderer.refreshMeshes(key, far, fresh, List.copyOf(keys)));
        assertTrue(far.containsKey(key)); // Timing-only revision on the same chunk.
        var resized = WeatherSurfaceCoatingRenderer.refreshMeshes(key, far, fresh, List.of(0));
        assertFalse(far.containsKey(key));
        assertTrue(resized.complete());
        far.put(key, List.of(0));
        assertFalse(WeatherSurfaceCoatingRenderer.refreshMeshes(key, far, null, List.of(0)).complete());
        assertFalse(far.containsKey(key)); // New chunk, even when geometry matches.
    }

    @Test void aChangingSnowlineOnlySpendsBuildsOnChangedEntries() {
        var keys = new ArrayList<GeometryKey>();
        // One fixed host identity. The key does not dereference the native block.
        for (int i = 0; i < 64; i++) keys.add(new GeometryKey(i, null, Kind.SNOW, 2));
        var cache = new ProgressiveMeshCache<GeometryKey, GeometryKey>(keys);
        for (int i = 0; i < 4; i++) assertEquals(16, cache.advance(16, key -> key));
        assertTrue(cache.complete());
        for (int i = 0; i < 8; i++) {
            int index = 55 - i;
            keys.set(index, new GeometryKey(index, null, Kind.SNOW, 1));
            cache = cache.reconcile(keys);
            assertEquals(63, cache.completed());
            assertNull(cache.value(index));
            assertEquals(1, cache.advance(16, key -> key));
            assertTrue(cache.complete());
        }
        keys.set(55, new GeometryKey(55, null, Kind.PUDDLE, 1));
        keys.remove(0);
        cache = cache.reconcile(keys);
        assertNull(cache.value(54));
        assertEquals(1, cache.advance(16, key -> key));
        for (int i = 0; i < keys.size(); i++) assertSame(keys.get(i), cache.value(i));
        assertSame(cache, cache.reconcile(keys));
    }
}
