package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.RiverHeadDecoration.Site;
import org.realisticworldgen.planet.RiverNetwork;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.RiverHeadDecoration.cachedSite;

class RiverHeadCacheTests {
    private final ConcurrentHashMap<Integer,Optional<Site>> sites=new ConcurrentHashMap<>();

    private static Site site(int head) {
        return new Site(847,head,RiverNetwork.Source.LAKE,null,false,
                512,-6192,0,72,1,0,0,new double[]{512},new double[]{-6192},0,
                false,0,0,0,.5,.5,0);
    }

    @Test void neighboringChunkCanFinishTheSameHeadWhileErosionIsPending() {
        // SMALL 847, chunks starting at (496,-6192) and (512,-6192) both select head 8072.
        var neighbor=site(8072);
        var result=cachedSite(sites,8072,()->{
            assertSame(neighbor,cachedSite(sites,8072,()->neighbor).orElseThrow());
            return site(8072);
        });
        assertSame(neighbor,result.orElseThrow());
        assertSame(result,cachedSite(sites,8072,()->fail("rebuilt a completed site")));
    }

    @Test void nestedHeadsInTheSameBinKeepBothResultsIncludingAbsence() {
        // The initial 16-bin table puts these two small integer keys in the same bin.
        var other=site(8088);
        var empty=cachedSite(sites,8072,()->{
            assertSame(other,cachedSite(sites,8088,()->other).orElseThrow());
            return null;
        });
        assertTrue(empty.isEmpty());
        assertSame(empty,cachedSite(sites,8072,()->fail("retried a cached absence")));
        assertSame(other,cachedSite(sites,8088,()->fail("lost the other site")).orElseThrow());
        assertEquals(2,sites.size());
    }

    @Test void failedTerrainReadPropagatesAndAllowsRetry() {
        var cause=new IllegalStateException("erosion failed");
        assertSame(cause,assertThrows(IllegalStateException.class,
                ()->cachedSite(sites,8072,()->{throw cause;})));
        assertTrue(sites.isEmpty());
        assertEquals(8072,cachedSite(sites,8072,()->site(8072)).orElseThrow().head());
    }
}
