package org.realisticworldgen.client.clouds.gpu;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.PackedFace;

import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class TileUploadFailureTests {
    private final TileStore<ByteBuffer> store = new TileStore<>();
    private final Set<ByteBuffer> live = Collections.newSetFromMap(new IdentityHashMap<>());
    private final IllegalStateException rejected = new IllegalStateException("device rejected upload");
    private boolean rejectCreate;
    private int writesBeforeFailure = -1;
    private PackedTile newer;

    private final TileStore.Gpu<ByteBuffer> gpu = new TileStore.Gpu<>() {
        public ByteBuffer create(String label, long capacity) {
            if (rejectCreate) throw rejected;
            ByteBuffer buffer = ByteBuffer.allocate(Math.toIntExact(capacity));
            live.add(buffer);
            return buffer;
        }

        public void write(ByteBuffer buffer, byte[] data, int length) {
            if (writesBeforeFailure == 0) {
                if (newer != null) store.offer(newer);
                throw rejected;
            }
            if (writesBeforeFailure > 0) writesBeforeFailure--;
            buffer.put(0, data, 0, length);
        }

        public void close(ByteBuffer buffer) {
            assertTrue(live.remove(buffer), "closed twice");
        }
    };

    private static PackedTile tile(long key, int faces) {
        var body = new PackedTile.Faces(new byte[faces * PackedFace.BYTES], null);
        var rim = new PackedTile.Faces(new byte[8 * PackedFace.BYTES], null);
        return new PackedTile(key, body, rim, 0, 232, 0, 24, 8, 24);
    }

    @Test void failedGrowthCannotAdvertiseOldFacesOnAClosedOrUnwrittenBuffer() {
        for (boolean failAllocation : new boolean[]{true, false}) {
            store.offer(tile(1, 320));
            assertEquals(1, store.drain(gpu, TileStore.BUDGET_LOW, 0));
            store.offer(tile(1, 640));
            rejectCreate = failAllocation;
            writesBeforeFailure = 0;
            assertSame(rejected, assertThrows(IllegalStateException.class,
                    () -> store.drain(gpu, TileStore.BUDGET_LOW, 1)));
            assertNull(store.get(1));
            assertTrue(live.isEmpty());
            assertEquals(store.allocations(), store.frees());
            rejectCreate = false;
            writesBeforeFailure = -1;
        }
    }

    @Test void failedRimRetiresBothPartsButKeepsANewerOfferAndUnrelatedTile() {
        var other = tile(2, 64);
        store.offer(other);
        store.offer(tile(1, 320));
        assertEquals(2, store.drain(gpu, TileStore.BUDGET_LOW, 0));
        store.offer(tile(1, 321));
        newer = tile(1, 322);
        writesBeforeFailure = 1;
        assertSame(rejected, assertThrows(IllegalStateException.class,
                () -> store.drain(gpu, TileStore.BUDGET_LOW, 1)));
        assertNull(store.get(1));
        assertSame(other, store.get(2).placement());
        assertEquals(2, live.size());
        assertEquals(1, store.pending());
        writesBeforeFailure = -1;
        assertEquals(1, store.drain(gpu, TileStore.BUDGET_LOW, 2));
        assertSame(newer, store.get(1).placement());
        store.clear(gpu);
        assertTrue(live.isEmpty());
        assertEquals(store.allocations(), store.frees());
    }
}
