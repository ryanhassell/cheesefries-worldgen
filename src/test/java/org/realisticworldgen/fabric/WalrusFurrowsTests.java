package org.realisticworldgen.fabric;

import java.util.HashSet;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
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

    @Test void cornerChunksSeeTheSameFourSitesInEveryWrappedCopy() {
        for(int side:new int[]{8192,8208}) {
            var config=new PlanetConfig(side,128,24,.7,1,.45,63,PlanetConfig.Topology.WRAPPED,true);
            int half=side/2;
            int first=Math.floorDiv(-half,128),last=Math.floorDiv(half-1,128);
            WalrusFurrows.TileLookup tiles=(tx,tz)->{
                assertTrue(tx>=first&&tx<=last&&tz>=first&&tz<=last);
                if((tx!=first&&tx!=last)||(tz!=first&&tz!=last)) return null;
                return new Haulout(tx==first?4-half:half-4,tz==first?4-half:half-4,.25,31L*tx+tz);
            };
            for(int x:new int[]{-half,half}) for(int z:new int[]{-half,half}) {
                int minX=x&~15,minZ=z&~15;
                var found=WalrusFurrows.near(config,minX,minZ,minX+15,minZ+15,tiles);
                var expected=new HashSet<Haulout>();
                for(int dx:new int[]{-4,4}) for(int dz:new int[]{-4,4})
                    expected.add(new Haulout(x+dx,z+dz,.25,31L*(dx<0?last:first)+(dz<0?last:first)));
                assertEquals(4,found.size());
                assertEquals(expected,new HashSet<>(found));
            }
        }
    }

    @Test void boundedChunkOnlyIncludesRowsWithinTheField() {
        var sites=WalrusFurrows.near(PlanetConfig.Size.SMALL.config(),0,0,15,15,(tx,tz)->
                new Haulout(tx<0?-49:63,tz<0?-48:64,.5,1));
        assertEquals(java.util.List.of(new Haulout(63,-48,.5,1)),sites);
    }
}
