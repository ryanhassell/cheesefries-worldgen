package org.realisticworldgen.fabric;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.SeasonalCanopyChunkProvenance.*;

class SeasonalCanopyOwnershipTests {
    private static Leaf leaf(int x, int y, int z) {
        return new Leaf(new BlockPos(x, y, z).asLong(), SeasonalCanopySavedData.Leaf.OAK);
    }

    private static State saved(State state) {
        var tag = CODEC.encodeStart(NbtOps.INSTANCE, state).getOrThrow();
        return CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
    }

    @Test void freshAndSavedLedgersAgreeOnMissesAndRetiredLeaves() {
        var first = leaf(-16, 90, 0);
        var middle = leaf(-8, 91, 8);
        var last = leaf(-1, 92, 15);
        var previous = leaf(-2, 91, 14).position();
        var fresh = new State(SCHEMA, 847, List.of(last, first, middle), 2, Set.of(previous));
        assertFalse(owned(null, first.position()));
        assertFalse(owned(new State(SCHEMA, 847, List.of()), first.position()));
        for (var state : List.of(fresh, saved(fresh))) {
            assertTrue(SeasonalCanopyProvenanceService.validForChunk(state, new ChunkPos(-1, 0), 847));
            assertFalse(SeasonalCanopyProvenanceService.validForChunk(state, new ChunkPos(-1, 0), 848));
            assertFalse(SeasonalCanopyProvenanceService.validForChunk(state, new ChunkPos(0, 0), 847));
            for (var item : state.leaves()) assertTrue(owned(state, item.position()));
            for (var pos : List.of(previous, first.position() - 1, middle.position() + 1, last.position() + 1)) {
                assertFalse(owned(state, pos));
                assertSame(state, playerEdit(state, pos));
            }

            var edited = saved(playerEdit(state, middle.position()));
            assertEquals(List.of(first, last), edited.leaves());
            assertEquals(1, edited.projectionCursor());
            assertEquals(Set.of(previous, middle.position()), edited.playerEdits());
            assertSame(edited, playerEdit(edited, middle.position()));
            var replayed = SeasonalCanopyWriteCapture.merge(edited, 847, Map.of(middle.position(), middle));
            assertEquals(edited.playerEdits(), replayed.playerEdits());
            assertEquals(edited.leaves(), replayed.leaves());
        }
    }

    @Test void captureKeepsOnlyOwnedOrPendingRemovals() {
        var a = leaf(0, 64, 0);
        var b = leaf(3, 65, 7);
        var state = new State(SCHEMA, 847, List.of(a));
        var writes = new LinkedHashMap<Long, Leaf>();
        assertFalse(SeasonalCanopyWriteCapture.recordChange(state, writes, b.position(), null));
        assertTrue(writes.isEmpty());
        assertTrue(SeasonalCanopyWriteCapture.recordChange(state, writes, b.position(), b));
        assertTrue(SeasonalCanopyWriteCapture.recordChange(state, writes, b.position(), null));
        assertTrue(SeasonalCanopyWriteCapture.recordChange(state, writes, a.position(), null));
        assertTrue(SeasonalCanopyWriteCapture.merge(state, 847, writes).leaves().isEmpty());
    }
}
