package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.WeatherLoggedCoverRenderer.GeometryKey;
import org.realisticworldgen.fabric.WeatherLoggedCoverData.Kind;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.ArrayList;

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
