package org.realisticworldgen.fabric;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Salars;

import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LocatorClaimTests {
    private final PlanetModel model = new PlanetModel(99, PlanetConfig.Size.SMALL.config());

    private PlanetSites.Result find(String id, PlanetSites.Claim claim) {
        var query = new PlanetSites.Query(model, 0, 0, PlanetSites.wholePlanet(model), 5, Long.MAX_VALUE, claim);
        return PlanetSites.kind(id).search().find(query);
    }

    @Test void negativeCoordinatesUseTheSameQuartAsTheBiomeSource() {
        var q = new PlanetSites.Query(model, 0, 0, 10, 1, Long.MAX_VALUE,
                (x, y, z) -> x == -2 && y == -1 && z == 1);
        assertTrue(q.matches(-5, -1, 7));
        assertFalse(q.matches(-4, 0, 7));
        assertEquals(-6, PlanetSites.centre(-5));
        assertEquals(-2, PlanetSites.centre(-4));
        assertEquals(6, PlanetSites.centre(7));
    }

    @Test void mudApronsStayOnDryClaimedGroundAndRetryAnOverriddenQuart() {
        var mud = model.mudVolcanoes();
        var first = find("mud_volcanoes", null).hits().getFirst().site();
        var refused = new AtomicInteger();
        var hits = find("mud_volcanoes", (x, y, z) -> {
            if (x != (first.x() >> 2) || z != (first.z() >> 2)) return true;
            refused.incrementAndGet();
            return false;
        }).hits();
        assertTrue(refused.get() > 0);
        assertEquals(5, hits.size());
        assertTrue(hits.stream().map(h -> h.site()).anyMatch(s -> mud.field(s.x(), s.z()) == mud.field(first.x(), first.z())));
        for (var h : hits) {
            var s = h.site();
            assertTrue(mud.claims(s.x(), s.y(), s.z()));
            assertTrue(mud.claims(PlanetSites.centre(s.x()), PlanetSites.centre(s.y()), PlanetSites.centre(s.z())));
            assertTrue((s.x() >> 2) != (first.x() >> 2) || (s.z() >> 2) != (first.z() >> 2));
        }
    }

    @Test void salarWaypointsClearTheCrustAndCannotReturnAMaskedPan() {
        var pans = model.salars();
        var hits = find("salar", null).hits();
        assertFalse(hits.isEmpty());
        for (var hit : hits) {
            var s = hit.site();
            var ground = model.column(s.x(), s.z());
            assertFalse(Double.isFinite(ground.water()));
            var cover = pans.cover(s.x(), s.z(), ground.height());
            assertNotNull(cover);
            assertEquals(ground.top(model.config.seaLevel()) + (cover == Salars.Cover.RIDGE || pans.wet(s.x(), s.z()) ? 2 : 1), s.y());
            assertTrue(pans.claims(s.x(), PlanetSites.centre(s.y()), s.z()));
        }
        var masked = find("salar", (x, y, z) -> false);
        assertTrue(masked.hits().isEmpty());
        assertTrue(masked.sampledMiss());
    }

    @Test void brineBiomeIsCheckedUnderTheBoat() {
        int sea = model.config.seaLevel();
        var hits = find("brine_pools", (x, y, z) -> {
            assertTrue(y * 4 < sea);
            return model.brinePools().claims(x * 4 + 2, y * 4 + 2, z * 4 + 2);
        }).hits();
        assertEquals(1, hits.size());
        var s = hits.getFirst().site();
        assertEquals(sea + 1, s.y());
        assertTrue(model.brinePools().column(s.x(), s.z()).brine);
        assertTrue(find("brine_pools", (x, y, z) -> false).hits().isEmpty());
    }

    @Test void overridingBiomesCannotLeakThroughAnAlternateOrFallbackSite() {
        for (String id : new String[]{"peat_bogs", "volcano", "sabkha", "block_field", "luminescent_caves",
                "subterranean_river", "caldera", "crater_lake"}) {
            var attempts = new AtomicInteger();
            var masked = find(id, (x, y, z) -> {
                attempts.incrementAndGet();
                return false;
            });
            assertTrue(attempts.get() > 0, id);
            assertTrue(masked.sampledMiss(), id);
        }
    }

    @Test void noCandidateFieldsDifferFromRejectedWaypoints() {
        var result = find("tower_karst", (x, y, z) -> fail("no field on this seed"));
        assertTrue(result.complete());
        assertEquals(0, result.candidates());
        assertFalse(result.sampledMiss());
    }

    @Test void expiredSearchDoesNotReportAFalseAbsence() {
        var q = new PlanetSites.Query(model, 0, 0, PlanetSites.wholePlanet(model), 1, Long.MIN_VALUE,
                (x, y, z) -> fail("expired query resolved a biome"));
        var result = PlanetSites.kind("mud_volcanoes").search().find(q);
        assertFalse(result.complete());
        assertFalse(result.sampledMiss());
        assertNull(result.absence());
        assertTrue(result.hits().isEmpty());
    }
}
