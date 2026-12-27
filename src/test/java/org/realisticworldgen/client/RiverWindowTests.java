package org.realisticworldgen.client;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import org.realisticworldgen.fabric.RiverCurrentPackets;
import org.realisticworldgen.fabric.RiverCurrentPackets.Chunk;
import org.realisticworldgen.fabric.RiverCurrentPackets.Column;
import org.realisticworldgen.fabric.RiverCurrentPackets.State;

class RiverWindowTests {
    private static final int R = RiverCurrentPackets.RADIUS_CHUNKS;

    private static Column sample(int local, int phase) {
        return new Column(local, 61, 62 + phase, (short)32767, (short)0, (short)(210 + phase), (byte)phase);
    }

    private static State packet(int x, int z, long sequence, List<Chunk> updates) {
        return new State("minecraft:overworld", 1, sequence, x, z, updates);
    }

    @Test void movingWindowMatchesSparseReferenceAcrossNegativeChunks() {
        var reference = new HashMap<Long,Column>();
        RiverCurrentView.Window view = null;
        int comparisons = 0;
        for (int step = 0; step < 12; step++) {
            int cx = step - 6, cz = 3 - step;
            var sent = new ArrayList<Chunk>();
            reference.keySet().removeIf(key ->
                    Math.abs(((int)(key >> 32) >> 4) - cx) > R || Math.abs((key.intValue() >> 4) - cz) > R);
            for (int x = cx-R; x <= cx+R; x++) for (int z = cz-R; z <= cz+R; z++) {
                if (step != 0 && Math.floorMod(x + 3*z + step, 4) != 0) continue;
                var cells = new ArrayList<Column>();
                for (int local = 0; local < 256; local++) {
                    long key = key((x << 4) + (local & 15), (z << 4) + (local >> 4));
                    if ((local + step) % 13 == 0 && (step + z) % 5 != 2) {
                        var c = sample(local, step);
                        cells.add(c);
                        reference.put(key, c);
                    } else reference.remove(key);
                }
                sent.add(new Chunk(x,z,cells));
            }
            view = new RiverCurrentView.Window(view, packet(cx,cz,step,sent));
            for (int x = (cx-R-1)*16; x < (cx+R+2)*16; x++)
                for (int z = (cz-R-1)*16; z < (cz+R+2)*16; z++) {
                    assertSame(reference.get(key(x,z)), view.sample(x,z));
                    comparisons++;
                }
        }
        assertEquals(12 * 256 * (2*R+3) * (2*R+3), comparisons);
    }

    private static long key(int x, int z) { return ((long)x << 32) ^ (z & 0xffffffffL); }

    @Test void surfaceAndStepLipCarryThePacketCurrentButNotTheTallFallAbove() {
        var c = new Column(255, 60, 62, (short)-32767, (short)0, (short)39321, (byte)0);
        var view = new RiverCurrentView.Window(null, packet(-1,-1,1,List.of(new Chunk(-1,-1,List.of(c)))));
        var column = view.sample(-1,-1);
        for (int y = 60; y <= 64; y++) {
            var velocity = RiverCurrentView.velocityAt(column, y);
            assertNotNull(velocity, "water y=" + y);
            assertEquals(-.18, velocity.x, 1e-7);
            assertEquals(0, velocity.y);
            assertEquals(0, velocity.z);
        }
        assertNull(RiverCurrentView.velocityAt(column, 59));
        assertNull(RiverCurrentView.velocityAt(column, 65));
        assertNull(RiverCurrentView.velocityAt(view.sample(0,-1), 64));
        var empty = new RiverCurrentView.Window(view, packet(-1,-1,2,List.of(new Chunk(-1,-1,List.of()))));
        assertNull(RiverCurrentView.velocityAt(empty.sample(-1,-1), 64));
    }

    @Test void removalAndReplacementNeverChangeAlreadyPublishedSnapshots() {
        var a = sample(255, 1);
        var b = sample(0, 2);
        var old = new RiverCurrentView.Window(null, packet(-1,-1,1,List.of(new Chunk(-1,-1,List.of(a)))));
        var updated = new RiverCurrentView.Window(old, packet(-1,-1,2,List.of(new Chunk(-1,-1,List.of(b)))));
        var cleared = new RiverCurrentView.Window(updated, packet(-1,-1,3,List.of(new Chunk(-1,-1,List.of()))));
        assertSame(a, old.sample(-1,-1));
        assertNull(old.sample(-16,-16));
        assertNull(updated.sample(-1,-1));
        assertSame(b, updated.sample(-16,-16));
        assertNull(cleared.sample(-16,-16));
        assertNull(new RiverCurrentView.Window(updated, packet(9999,1000,4,List.of())).sample(-16,-16));
        assertNull(new RiverCurrentView.Window(null, packet(-1,-1,5,List.of())).sample(-16,-16));
    }
}
