package org.realisticworldgen.fabric;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.realisticworldgen.planet.BubbleTestPlanet;
import org.realisticworldgen.planet.CaveRivers;
import org.realisticworldgen.planet.GlowCaves;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Salars;

import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LocatorClaimTests {
    private final PlanetModel model = new PlanetModel(99, PlanetConfig.Size.SMALL.config());

    // Shelf shaping left SMALL 99 without exposed salar crust. SMALL 5 has two pans with usable quarts.
    private final PlanetModel saltPlanet = new PlanetModel(5, PlanetConfig.Size.SMALL.config());

    private PlanetSites.Result find(String id, PlanetSites.Claim claim) {
        return find(model, id, claim);
    }

    private static PlanetSites.Result find(PlanetModel model, String id, PlanetSites.Claim claim) {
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
        checkSalarWaypoints(saltPlanet, 2);
    }

    private static void checkSalarWaypoints(PlanetModel model, int expected) {
        var pans = model.salars();
        var hits = find(model, "salar", null).hits();
        assertEquals(expected, hits.size());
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
        var masked = find(model, "salar", (x, y, z) -> false);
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

    @Test void narrowSalarStripBetweenSpokesIsVisitedOnce() {
        // One independently confirmed salar quart, (+4,+36) from the eastern pan's central quart.
        // The old eight-block spokes missed it. The first physical landing is a glacial lake claim.
        checkSalarStrip(saltPlanet, 1291 + 1570, -5082, -1914);
    }

    private static void checkSalarStrip(PlanetModel model, int count, int bx, int bz) {
        var seen = new java.util.HashSet<Long>();
        var masked = find(model, "salar", (x, y, z) -> {
            assertTrue(seen.add(((long)x << 32) ^ (z & 0xffffffffL)));
            return false;
        });
        assertTrue(masked.sampledMiss());
        assertEquals(count, seen.size());
        var hits = find(model, "salar", (x, y, z) -> x * 4 + 2 == bx && z * 4 + 2 == bz).hits();
        assertEquals(1, hits.size());
        var site = hits.getFirst().site();
        assertEquals(bx, site.x());
        assertEquals(bz, site.z());
    }

    @Test void nearCanUseThePoolEdgeWhenItsDeepestColumnIsBeyondTheRadius() {
        // The normal waypoint is (-871,-2921). A confirmed pool column lies on this radius.
        var query = new PlanetSites.Query(model, -888.5, -2919.5, 16, 3, Long.MAX_VALUE,
                (x, y, z) -> model.brinePools().claims(x * 4 + 2, y * 4 + 2, z * 4 + 2));
        var hits = PlanetSites.kind("brine_pools").search().find(query).hits();
        assertEquals(1, hits.size());
        var hit = hits.getFirst();
        assertTrue(hit.distance() <= 16);
        assertEquals(model.config.seaLevel() + 1, hit.site().y());
        assertTrue(model.brinePools().column(hit.site().x(), hit.site().z()).brine);
    }

    @Test void glowCaveCanLandOnTheRaisedBankAboveARiverQuart() {
        // SMALL 99. The river quart at Y 86 sits immediately below the glow quart at Y 90.
        checkGlowBank(model, -3976, 88, -859);
        assertTrue(model.caveRivers().column(-3974, -858).river(86, 86));
    }

    @Test void recoveredPlanetKeepsTheOriginalStripAndRaisedBank() {
        var original = BubbleTestPlanet.original(99, PlanetConfig.Size.SMALL.config());
        checkSalarWaypoints(original, 1);
        // Natron normally wins all thirteen. Admit just the original off-spoke quart.
        checkSalarStrip(original, 13, -4838, -214);
        checkGlowBank(original, -3804, 84, -954);
    }

    private static void checkGlowBank(PlanetModel model, int bx, int by, int bz) {
        var query = new PlanetSites.Query(model, bx + .5, bz + .5, 16, 3, Long.MAX_VALUE,
                (x, y, z) -> x == (bx >> 2) && y == (by >> 2) && z == (bz >> 2));
        var hits = PlanetSites.kind("luminescent_caves").search().find(query).hits();
        assertEquals(1, hits.size());
        var s = hits.getFirst().site();
        assertEquals(bx, s.x());
        assertEquals(by, s.y());
        assertEquals(bz, s.z());
        var quart = model.caveRivers().column(PlanetSites.centre(bx), PlanetSites.centre(bz));
        int y = PlanetSites.centre(by);
        assertTrue(quart.passage(y, y));
        assertFalse(quart.river(y, y));
        var surface = model.column(bx & ~3, bz & ~3);
        assertTrue(GlowCaves.climate(surface.height(), surface.temperature(), surface.moisture(), model.config.seaLevel()));
        var c = model.caveRivers().column(s.x(), s.z());
        assertTrue(c.floor > c.level);
        assertEquals(c.floor + 1, s.y());
        assertEquals(CaveRivers.Block.SEAL, c.at(s.y() - 1));
        assertEquals(CaveRivers.Block.AIR, c.at(s.y()));
        assertEquals(CaveRivers.Block.AIR, c.at(s.y() + 1));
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
