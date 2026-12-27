package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

class DryValleyLocatorTests {
    private static final PlanetModel MODEL = new PlanetModel(847,
            new PlanetConfig(4096,32,12,.7,1,.45,63,PlanetConfig.Topology.BOUNDED,true));

    @Test void bothLookupsExplainTheDormantBiomeWithoutPromisingASite() {
        var kind = PlanetSites.kind("dry_valleys");
        assertNotNull(kind);
        assertSame(kind, PlanetSites.byBiome("realistic_worldgen:dry_valleys"));
        var result = kind.search().find(new PlanetSites.Query(MODEL,-16,15,4096,1,Long.MAX_VALUE,
                (x,y,z) -> fail("A dormant biome should never query a landing")));
        assertTrue(result.complete());
        assertTrue(result.hits().isEmpty());
        assertEquals(0, result.candidates());
        assertEquals(0, result.examined());
        assertEquals("the planet generator does not place this biome", result.absence());
    }

    @Test void exhaustedBudgetStillReturnsAnIncompleteSearch() {
        var result = PlanetSites.kind("dry_valleys").search().find(
                new PlanetSites.Query(MODEL,0,0,128,1,System.nanoTime()-1));
        assertFalse(result.complete());
        assertTrue(result.hits().isEmpty());
        assertNull(result.absence());
    }
}
