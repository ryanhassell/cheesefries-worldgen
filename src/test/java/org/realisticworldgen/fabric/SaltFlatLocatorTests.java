package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.SubBiomes;

import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SaltFlatLocatorTests {
    // Cell 903 has dry samples at Z -502, -481 and -459, in that order.
    private final PlanetModel model = new PlanetModel(99, new PlanetConfig(
            4096, 48, 12, .5, 1, .45, 63, PlanetConfig.Topology.BOUNDED, true));

    private PlanetSites.Result find(int z, int radius, PlanetSites.Claim claim) {
        var query = new PlanetSites.Query(model, 1354.5, z + .5, radius, 1, Long.MAX_VALUE, claim);
        return PlanetSites.kind("salt_flats").search().find(query);
    }

    @Test void firstDryPointOutsideTheRadiusDoesNotHideThePanUnderfoot() {
        var ground = model.column(1354, -481);
        assertTrue(SubBiomes.saltFlat(model, ground, 1354, -481));
        assertEquals(121, ground.top(63));
        assertEquals(120, (int) Math.floor(ground.height()));
        var result = find(-481, 16, null);
        assertEquals(1, result.hits().size());
        var hit = result.hits().getFirst();
        assertEquals(0, hit.distance());
        assertEquals(new PlanetSites.Site(1354, 122, -481, "evaporite floor at Y 121"), hit.site());
    }

    @Test void zoomedNeighborCanOverrideTheFirstQuartWithoutHidingTheNextLanding() {
        var edge = new PlanetSites.Claim() {
            public boolean at(int x, int y, int z) { return true; }
            public boolean atBlock(int x, int y, int z) { return x == 1354 && y == 122 && z == -481; }
        };
        var result = find(-481, 32, edge);
        assertEquals(1, result.hits().size());
        assertEquals(-481, result.hits().getFirst().site().z());
        assertTrue(find(-481, 32, (x, y, z) -> false).sampledMiss());
    }

    @Test void firmFirstPointAndTimeoutSemanticsAreUnchanged() {
        var first = find(-502, 16, null).hits().getFirst().site();
        assertEquals(new PlanetSites.Site(1354, 115, -502, "evaporite floor at Y 114"), first);
        var expired = new PlanetSites.Query(model, 1354.5, -480.5, 16, 1, Long.MIN_VALUE,
                (x, y, z) -> fail("expired lookup"));
        var result = PlanetSites.kind("salt_flats").search().find(expired);
        assertFalse(result.complete());
        assertFalse(result.sampledMiss());
    }
}
