package org.realisticworldgen.fabric;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.PlanetSites.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MoorDeltaLocatorTests {
    private final PlanetModel model = new PlanetModel(847L, PlanetConfig.Size.SMALL.config());

    @Test void habitatSearchNeedsAClaimAndHonorsTheDeadline() {
        for (String id : List.of("heather_moor", "inland_delta")) {
            var kind = kind(id);
            assertSame(kind, byBiome("realistic_worldgen:" + id));
            var unavailable = kind.search().find(new Query(model, 0, 0, 100, 1, Long.MAX_VALUE));
            assertTrue(unavailable.hits().isEmpty());
            assertNotNull(unavailable.absence());
            assertEquals(0, unavailable.examined());
            var expired = kind.search().find(new Query(model, 0, 0, 100, 1, Long.MIN_VALUE,
                    (x, y, z) -> fail("expired search reached the resolver")));
            assertFalse(expired.complete());
            assertNull(expired.absence());
        }
    }

    @Test void moorRetriesTheNextDryPointAfterABlockLevelVeto() {
        // Small 847. Two independently resolved moor centres on the same upland.
        int x = -7454, z = -3678;
        var rejected = new AtomicInteger();
        var claim = new Claim() {
            public boolean at(int qx, int qy, int qz) {
                return qx == (x >> 2) && (qz == (z >> 2) || qz == ((z + 64) >> 2));
            }
            public boolean atBlock(int bx, int by, int bz) {
                if (!Claim.super.atBlock(bx, by, bz)) return false;
                if (bz == z) {
                    rejected.incrementAndGet();
                    return false;
                }
                return true;
            }
        };
        var search = kind("heather_moor").search();
        var close = search.find(new Query(model, x + .5, z + .5, 63, 1, Long.MAX_VALUE, claim));
        assertTrue(close.sampledMiss());
        assertTrue(rejected.get() > 0);
        var found = search.find(new Query(model, x + .5, z + .5, 64, 1, Long.MAX_VALUE, claim));
        assertEquals(1, found.hits().size());
        var hit = found.hits().getFirst();
        assertEquals(64, hit.distance());
        assertEquals(x, hit.site().x());
        assertEquals(z + 64, hit.site().z());
        assertEquals(131, hit.site().y());
        assertFalse(Double.isFinite(model.column(x, z + 64).water()));
    }

    @Test void crossSectionsProbeBothBanksOfANarrowTerminalReach() {
        // Medium 847 near reach 105229. A longitudinal centreline misses both banks.
        var samples = new ArrayList<int[]>();
        MoorDeltaLocator.banks(samples, 1734, -6386, 0, 1, 18.2);
        assertTrue(samples.stream().anyMatch(p -> centre(p[0]) == 1702 && centre(p[1]) == -6386));
        assertTrue(samples.stream().anyMatch(p -> centre(p[0]) == 1766 && centre(p[1]) == -6386));
        assertFalse(samples.stream().anyMatch(p -> centre(p[0]) == 1734));
        int count = samples.size();
        MoorDeltaLocator.banks(samples, 0, 0, 0, 0, 18.2);
        assertEquals(count, samples.size());
    }
}
