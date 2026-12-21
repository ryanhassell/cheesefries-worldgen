package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.DryWashSurge;
import org.realisticworldgen.planet.FlashFloodTrigger;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetGrid;
import org.realisticworldgen.planet.PrecipitationRouter;

import static org.junit.jupiter.api.Assertions.*;

class FlashFloodAuthorityTests {
    private static final PlanetConfig CONFIG =
            new PlanetConfig(8192,128,32,.70,1,.45,63,PlanetConfig.Topology.BOUNDED,true);
    private static final PlanetGrid GRID = new PlanetGrid(CONFIG);

    @Test void aRecoveryGapCannotFallBackToLocalRain() {
        var router = PrecipitationRouter.gapFromZero(847);
        var driver = new PrecipitationRouterService.Driver(router,-1);
        assertEquals(PrecipitationRouterService.Event.RESUMED, driver.step(
                new PrecipitationRouterService.Facts(4800,true,true,5000,4800,false,true,0,false)));
        assertEquals(PrecipitationRouter.Mode.GAP, router.modeAt(6400));
        assertEquals(PrecipitationRouter.Mode.LEDGER, router.modeAt(24000));
        var canyon = SlotCanyonFlood.choose(l -> SlotCanyonFlood.ledgerCatchment(GRID,CONFIG,router,6400),
                null, () -> fail("GAP must not consult local rain at the canyon head"));
        var wash = DryWashFlood.choose(l -> DryWashFlood.ledgerWash(GRID,CONFIG,router,6400),
                null, () -> fail("GAP must not consult local rain over the wash"));
        assertEquals(FlashFloodTrigger.Storm.none(6400,false), canyon.storm(null,30000));
        assertEquals(DryWashFlood.WashStorm.none(6400,false), wash.storm(0,0,30000));
    }

    @Test void noRouterRetainsTheLegacyBinding() {
        assertNull(SlotCanyonFlood.ledgerCatchment(GRID,CONFIG,null,6400));
        assertNull(DryWashFlood.ledgerWash(GRID,CONFIG,null,6400));
    }

    @Test void theNewLedgerSegmentStartsWithItsOwnStormEvenWhenOldRainIsRetained() {
        var router = PrecipitationRouter.ledgerFromZero(847);
        router.bind(new SlotCanyonFloodTriggerTests.WetLedger(21000,.004));
        router.fallbackToGap(22800);
        assertEquals(24000,router.resume(23000,22800));
        var source = new SlotCanyonFlood.RouterRingSource(router);
        int[] cells = FlashFloodTrigger.catchment(GRID,CONFIG,0,0);
        assertEquals(49,cells.length);
        assertEquals(1700,FlashFloodTrigger.evaluate(source.steps(cells,22700),22700).age());
        assertNull(source.steps(cells,23600));
        assertNull(source.steps(cells,24000));
        var first = FlashFloodTrigger.evaluate(source.steps(cells,24020),24020);
        assertEquals(24000,first.began());
        assertEquals(20,first.age());
        var early = DryWashFlood.ledgerWash(GRID,CONFIG,router,24100).storm(0,0,50000);
        assertEquals(100,early.storm().age());
        assertEquals(0,DryWashSurge.level(early.rate(),early.storm().age(),true,0));
        var ready = DryWashFlood.ledgerWash(GRID,CONFIG,router,24600).storm(0,0,50000);
        assertEquals(600,ready.storm().age());
        assertEquals(.65,DryWashSurge.level(ready.rate(),ready.storm().age(),true,0),1e-9);
    }

    @Test void aDryRestartCannotResurrectRainBeforeTheGap() {
        var router = PrecipitationRouter.ledgerFromZero(847);
        router.bind(new SlotCanyonFloodTriggerTests.WetLedger(21000,.004));
        var source = new SlotCanyonFlood.RouterRingSource(router);
        int[] cells = DryWashSurge.catchment(GRID,0,0);
        assertTrue(FlashFloodTrigger.evaluate(source.steps(cells,22700),22700).raining());
        router.fallbackToGap(22800);
        router.resume(23000,22800);
        var wash = DryWashFlood.ledgerWash(GRID,CONFIG,router,24000).storm(0,0,51000);
        assertFalse(wash.storm().exists());
        assertEquals(0,wash.rate());
    }
}
