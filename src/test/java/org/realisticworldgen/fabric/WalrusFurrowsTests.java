package org.realisticworldgen.fabric;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.WalrusFurrows.Haulout;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.WalrusFurrows.cached;

class WalrusFurrowsTests {
    private final ConcurrentHashMap<Long,Optional<Haulout>> tiles=new ConcurrentHashMap<>();

    @Test void waitingWorkerCanFinishAnotherChunkInTheSameTile() {
        // SMALL seed 0 at (0,-6304). A join in FineErosion can run a second chunk on the waiting thread.
        var inner=Optional.of(new Haulout(4,-6300,0.5,42));
        var outer=cached(tiles,0,-50,()->{
            assertSame(inner,cached(tiles,0,-50,()->inner));
            return Optional.of(new Haulout(4,-6300,0.5,42));
        });
        assertSame(inner,outer);
        assertSame(inner,cached(tiles,0,-50,()->fail("repeated the completed search")));
        assertEquals(1,tiles.size());
    }

    @Test void nestedDiagonalTileWithSameHashKeepsBothResults() {
        // Long hashes the packed coordinates by XOR. These distinct tiles share a map bin.
        assertEquals(0 ^ -50,1 ^ -49);
        var coast=Optional.of(new Haulout(132,-6268,0.5,42));
        var empty=cached(tiles,0,-50,()->{
            assertSame(coast,cached(tiles,1,-49,()->coast));
            return Optional.empty();
        });
        assertTrue(empty.isEmpty());
        assertTrue(cached(tiles,0,-50,()->fail("repeated an empty search")).isEmpty());
        assertSame(coast,cached(tiles,1,-49,()->fail("lost the neighboring tile")));
        assertEquals(2,tiles.size());
    }

    @Test void failedSearchPropagatesAndCanBeRetried() {
        var failure=new IllegalStateException("erosion failed");
        assertSame(failure,assertThrows(IllegalStateException.class,
                ()->cached(tiles,0,-50,()->{throw failure;})));
        assertTrue(tiles.isEmpty());
        assertTrue(cached(tiles,0,-50,Optional::empty).isEmpty());
    }
}
