package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

final class RiverDeltaTests {
    @Test void pondTransitionsAreCoalescedAndLevelLocal() {
        Object level=new Object();
        var cols=new long[]{BlockPos.asLong(-17,65,1),BlockPos.asLong(-18,66,2),BlockPos.asLong(2,67,-1)};
        var west=StandingWater.key(-2,0);
        var east=StandingWater.key(0,-1);
        StandingWater.add(level,cols);
        assertTrue(StandingWater.drainChanges(new Object()).isEmpty());
        assertEquals(Set.of(west,east),StandingWater.drainChanges(level));
        StandingWater.add(level,cols);
        assertTrue(StandingWater.drainChanges(level).isEmpty());
        StandingWater.remove(level,cols,67);
        assertEquals(Set.of(east),StandingWater.drainChanges(level));
        assertTrue(StandingWater.contains(level,-17,1));
        assertFalse(StandingWater.contains(level,2,-1));
        StandingWater.remove(level,cols,67);
        assertTrue(StandingWater.drainChanges(level).isEmpty());
        StandingWater.clear(level);
        assertEquals(Set.of(west),StandingWater.drainChanges(level));
    }
    @Test void anEmptyReplacementCanRevokeTheLastColumn() {
        var clear=new RiverCurrentPackets.Chunk(0,0,List.of());
        assertTrue(clear.columns().isEmpty());
    }
    @Test void aFullPacketDefersTheRestOfTheWindow() {
        var col=new RiverCurrentPackets.Sample(0,1,0,.1F,65,66,0,1);
        var walk=RiverCurrentPackets.walk(0,0,Set.of(),key->true,key->List.of(col),
                key->{throw new AssertionError();},()->false,1);
        assertTrue(walk.deferred());
        assertEquals(1,walk.hits().size());
    }
}
