package org.realisticworldgen.fabric;

import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.WeatherSurfaceCoatingData.*;

class CoatingSnapshotTests {
    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static State wire(long... positions) {
        var b=new RegistryFriendlyByteBuf(Unpooled.buffer(),null,null);
        try {
            b.writeVarInt(SCHEMA);b.writeVarLong(42);b.writeVarInt(positions.length);
            for(long position:positions) {
                b.writeLong(position);b.writeVarInt(Block.getId(Blocks.STONE.defaultBlockState()));
                b.writeByte(Kind.FROST.ordinal());b.writeVarInt(1);
                b.writeLong(200);b.writeLong(-1);b.writeVarLong(17);
            }
            var state=STREAM_CODEC.decode(b);
            assertFalse(b.isReadable());
            return state;
        } finally {
            b.release();
        }
    }

    @Test void orderedPacketIsReadyBeforeFirstRender() throws ReflectiveOperationException {
        var cache=State.class.getDeclaredField("sortedEntries");
        cache.setAccessible(true);
        for(var state:List.of(wire(),wire(-10),wire(Long.MIN_VALUE,-10,0,25,Long.MAX_VALUE))) {
            assertNotNull(cache.get(state));
            assertSame(cache.get(state),state.entries());
            assertEquals(42,state.revision());
            for(var entry:state.entries())assertSame(entry,state.get(entry.position()));
            assertThrows(UnsupportedOperationException.class,()->state.entries().clear());
        }
    }

    @Test void outOfOrderAndDuplicatePacketsKeepTheirOldRules() {
        assertEquals(wire(-7,8,9),wire(9,-7,8));
        assertThrows(IllegalArgumentException.class,()->wire(8,8));
        assertThrows(IllegalArgumentException.class,()->wire(8,-7,8));
    }

    @Test void updatesPreservePriorSnapshotAndCopyOnlyChangedShard() {
        var initial=wire(-8,8);
        var updated=initial.update(Map.of(8L,initial.get(8).withTiming(Timing.NONE)),Set.of(),43);
        assertEquals(SHARDS-1,initial.sharedShards(updated));
        assertEquals(200,initial.get(8).timing().lastObservedTick());
        assertEquals(Timing.NONE,updated.get(8).timing());
        assertSame(initial.get(-8),updated.get(-8));
        var cleared=updated.update(Map.of(),Set.of(-8L,8L),44);
        assertTrue(cleared.entries().isEmpty());
        assertEquals(2,initial.entries().size());
        var added=wire().update(Map.of(8L,initial.get(8)),Set.of(),45);
        assertEquals(List.of(initial.get(8)),added.entries());
    }
}
