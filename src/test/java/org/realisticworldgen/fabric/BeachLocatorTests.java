package org.realisticworldgen.fabric;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Sands;

import static org.junit.jupiter.api.Assertions.*;

class BeachLocatorTests {
    @Test void onlyTheSixMaterialSearchesUseBeachConfirmation() {
        assertEquals(6, PlanetSites.kinds().stream().filter(k -> PlanetSites.beachKind(k) != null).count());
        for (var sand : Sands.Kind.values()) {
            if (sand == Sands.Kind.TAN) continue;
            var kind = PlanetSites.kind(PlanetSites.beachId(sand));
            assertEquals(sand, PlanetSites.beachKind(kind));
            assertNull(kind.biome());
        }
        var bay = PlanetSites.byBiome("realistic_worldgen:bioluminescent_bay");
        assertEquals("bioluminescent_bay", bay.id());
        assertNull(PlanetSites.beachKind(bay));
        assertNull(PlanetSites.beachKind(PlanetSites.kind("mercury_caves")));
    }

    // SMALL 847 generated columns from the release server. Return the free Y above the
    // exposed block, including when the original column ends on grass or mangrove roots.
    @Test void loadedSearchUsesTheNearestMaterialAndRefreshesDistance() {
        assertLanding(664, -1288, 669, 64, -1293);
        assertLanding(5792, -3296, 5792, 63, -3297);
        assertLanding(1144, 2824, 1143, 64, 2824);
        assertLanding(-3936, 1440, -3936, 67, 1440);
        assertLanding(4472, 1176, 4472, 65, 1176);
    }

    private static void assertLanding(int x, int z, int tx, int y, int tz) {
        var hit = PlanetSites.nearbySand(0, 0, 16384, x, z,
                (px, pz) -> px == tx && pz == tz ? y : px == x + 8 && pz == z ? 72 : PlanetSites.NO_TOP, "verified");
        assertNotNull(hit);
        assertEquals(new PlanetSites.Site(tx, y + 1, tz, "verified"), hit.site());
        assertEquals(Math.hypot(tx + .5, tz + .5), hit.distance());
    }

    @Test void searchStaysWithinBothTheCommandRadiusAndItsLocalBudget() {
        var count = new AtomicInteger();
        assertNull(PlanetSites.nearbySand(.5, .5, 100, 0, 0, (x, z) -> {
            count.incrementAndGet();
            assertTrue(x * x + z * z <= 64);
            return PlanetSites.NO_TOP;
        }, ""));
        assertEquals(197, count.get());
        var hit = PlanetSites.nearbySand(.5, .5, 10, 10, 0, (x, z) -> {
            assertTrue(x * x + z * z <= 100);
            return x == 9 && z == 0 ? 66 : PlanetSites.NO_TOP;
        }, "");
        assertEquals(9, hit.distance());
        assertEquals(67, hit.site().y());
    }

    @Test void aSampleMissNeverClaimsMaterialIsAbsent() {
        var complete = PlanetCommands.beachMiss("olivine sand beaches", true);
        assertTrue(complete.contains("sampled"));
        assertTrue(complete.contains("patches"));
        assertFalse(complete.contains("has no"));
        assertTrue(PlanetCommands.beachMiss("quartz sand beaches", false).contains("timed out"));
    }

    @Test void estimatedShoreRespectsTheBlockBiomeAndNeverClaimsPlacedSand() {
        var model = new PlanetModel(847, PlanetConfig.Size.SMALL.config());
        var q = new PlanetSites.Query(model, 664.5, -1287.5, 128, 1, Long.MAX_VALUE);
        var result = PlanetSites.kind("quartz_sand_beach").search().find(q);
        var nearby = result.hits().getFirst();
        assertTrue(nearby.distance() <= 8, "missed the quartz strand between coarse samples");
        var site = nearby.site();
        var column = model.column(site.x(),site.z());
        assertEquals(org.realisticworldgen.planet.Shores.Kind.BEACH,
                org.realisticworldgen.planet.Shores.at(model,site.x(),site.z(),column));
        assertEquals(Sands.Kind.QUARTZ,Sands.of(model).at(site.x(),site.z(),0));
        // Preserve the old coarse hint as a separate test of refinement across a biome boundary.
        var original = new PlanetSites.Hit(new PlanetSites.Site(664,65,-1288,"estimated beach area"),0);
        // Recorded dry shore next to the swamp on SMALL 847. Supply just this matching
        // column to check the model path without inventing a live chunk in a unit test.
        var hint = PlanetSites.beachEstimate(q, original, Sands.Kind.QUARTZ,
                (x, y, z) -> x == 669 && y == 64 && z == -1293);
        assertEquals(669, hint.site().x());
        assertEquals(-1293, hint.site().z());
        assertEquals(65, hint.site().y());
        assertTrue(hint.site().note().contains("unverified"));
        assertSame(original, PlanetSites.beachEstimate(q, original, Sands.Kind.QUARTZ, (x, y, z) -> false));
        var expired = new PlanetSites.Query(model, q.x(), q.z(), q.radius(), q.limit(), Long.MIN_VALUE);
        assertSame(original, PlanetSites.beachEstimate(expired, original, Sands.Kind.QUARTZ,
                (x, y, z) -> fail("An expired query must not resolve a biome")));
    }
}
