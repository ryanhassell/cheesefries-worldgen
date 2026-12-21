package org.realisticworldgen.fabric;

import java.util.HashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtOps;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PowderReviewTests {
    private static final long MODEL = 847;
    private static final PowderSnowLayerSavedData.Column THIN =
            new PowderSnowLayerSavedData.Column(13, 9, 1, List.of(1));

    private static long base(int i) {
        return new BlockPos(-64 + i % 16, 70 + i / 256, 32 + i / 16 % 16).asLong();
    }

    private static PowderSnowLayerSavedData ledger(int size) {
        var data = new PowderSnowLayerSavedData();
        for (int i = 0; i < size; i++) assertTrue(data.put(MODEL, base(i), THIN));
        return data;
    }

    @Test void bothNewAndReloadedDriftsFinishInBoundedVisits() {
        assertNull(ledger(0).beginReview(-4, 2));
        for (int size : new int[]{1, 64, 65, 128, 256}) {
            var fresh = ledger(size);
            var codec = PowderSnowLayerSavedData.CODEC;
            var saved = codec.encodeStart(NbtOps.INSTANCE, fresh).getOrThrow();
            for (var data : List.of(fresh, codec.parse(NbtOps.INSTANCE, saved).getOrThrow())) {
                var review = data.beginReview(-4, 2);
                var seen = new HashSet<Long>();
                for (int offset = 0; offset < size; offset += 64) {
                    int prior = seen.size();
                    boolean more = review.advance(data, (pos, column) -> {
                        assertTrue(seen.add(pos));
                        assertEquals(THIN, column);
                    });
                    assertEquals(Math.min(64, size - offset), seen.size() - prior);
                    assertEquals(offset + 64 < size, more);
                }
                assertEquals(size, seen.size());
                assertFalse(review.advance(data, (pos, column) -> fail("completed review repeated")));
                assertEquals(saved, codec.encodeStart(NbtOps.INSTANCE, data).getOrThrow());
            }
        }
    }

    @Test void editsAreReadLiveAndNewColumnsWaitForTheNextReview() {
        var data = ledger(128);
        var review = data.beginReview(-4, 2);
        assertTrue(review.advance(data, (pos, column) -> assertTrue(data.remove(pos))));
        assertTrue(data.remove(base(80)));
        var deeper = new PowderSnowLayerSavedData.Column(13, 9, 1, List.of(8, 2));
        assertTrue(data.put(MODEL, base(90), deeper));
        assertTrue(data.put(MODEL, base(128), THIN));
        var otherChunk = BlockPos.of(base(0)).east(16).asLong();
        assertTrue(data.put(MODEL, otherChunk, THIN));

        var seen = new HashSet<Long>();
        assertFalse(review.advance(data, (pos, column) -> {
            assertTrue(seen.add(pos));
            if (pos == base(90)) assertEquals(deeper, column);
        }));
        assertEquals(63, seen.size());
        assertTrue(seen.contains(base(90)));
        assertFalse(seen.contains(base(80)));
        assertFalse(seen.contains(base(128)));
        assertFalse(seen.contains(otherChunk));
        seen.clear();
        assertFalse(data.beginReview(-4, 2).advance(data, (pos, column) -> seen.add(pos)));
        assertEquals(64, seen.size());
        assertTrue(seen.contains(base(128)));
        assertFalse(seen.contains(otherChunk));
        assertEquals(THIN, data.column(MODEL, otherChunk));
    }
}
