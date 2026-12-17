package org.realisticworldgen.fabric;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.CellPrecipitation;
import org.realisticworldgen.planet.PrecipitationRouter;
import org.realisticworldgen.planet.SurfaceSnowBudget;
import org.realisticworldgen.planet.Year;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * FX-12 (CLOUD-LIVE CL-2): the snow send gate. Three parts, each with the unit rows of CLOUD-LIVE.md section 7: a dry span on a
 * zero pack is one cursor move (step 1), the held chunks' cells are visited first and their timer starts at the first
 * admission refusal (step 2), and a new world needs no spin-up because its ledger origin is recorded (step 3).
 */
class SnowSendGateTests {
    private static final long SLICE = SurfaceSnowService.SLICE_TICKS;
    private static final SurfaceSnowService.Source SOURCE = new SurfaceSnowService.Source(11, 13);
    private static final SurfaceSnowBudget.Policy POLICY = SurfaceSnowBudget.Policy.temperate();
    /** The user's new world opened at day-clock tick 528,000 (day 23 of 32); the ledger retains from there. */
    private static final long OPEN = 528_000;
    private static final int CELL = 42;

    /** A dry source whose temperature varies along the year, so one big step and many small ones differ on a real pack. */
    private static SurfaceSnowService.DrySource dry() {
        return (cell, from, to) -> new SurfaceSnowService.Day(new CellPrecipitation(0, 0), ((from / SLICE) % 7) - 2.0);
    }

    private static SurfaceSnowService.Routed routed(PrecipitationRouter router, long firstRetained) {
        return new SurfaceSnowService.Routed(router,
                (cell, from) -> { throw new AssertionError("no catalog on a LEDGER-from-0 level"); },
                (cell, slice) -> { throw new AssertionError("no closed slice in this test"); },
                dry(), () -> firstRetained);
    }

    private record Run(int visits, long dry, SurfaceSnowBudget.State state) {}

    /** Visits the cell until its cursor reaches {@code OPEN}, as the server tick does (one advance call a visit). */
    private static Run visitsToReady(SurfaceSnowSavedData data, SurfaceSnowService.Routed routed) {
        int visits = 0;
        long dry = 0;
        while (data.cells().get(CELL) == null || data.cells().get(CELL).nextWeatherTick() < OPEN) {
            dry += SurfaceSnowService.advance(data, SOURCE, OPEN + 5, List.of(CELL), routed).drySubstitutedTicks();
            if (++visits > 1000) fail("never ready");
        }
        return new Run(visits, dry, data.cells().get(CELL));
    }

    /** The slice-by-slice replay the jump must equal, field for field: every dropped slice credited dry on its own. */
    private static SurfaceSnowBudget.State sliceBySlice(SurfaceSnowBudget.State from, long to) {
        var state = from;
        var dry = dry();
        while (state.nextWeatherTick() < to) {
            long end = state.nextWeatherTick() + SLICE;
            var day = dry.day(CELL, state.nextWeatherTick(), end);
            state = SurfaceSnowBudget.advance(POLICY, state, end, day.precipitation(), day.meanSurfaceCelsius()).state();
        }
        return state;
    }

    // ---- step 1: zero-pack dry spans jump ----

    @Test void aFreshCellOfANewWorldNeedsOneVisitAndEndsInTheSliceBySliceState() {
        var router = PrecipitationRouter.ledgerFromZero(5);
        var data = new SurfaceSnowSavedData();
        var run = visitsToReady(data, routed(router, OPEN));
        // 440 dropped slices at 48 a visit were 10 visits before the jump (CLOUD-LIVE-C.md C.1).
        assertEquals(1, run.visits(), "the whole dry span of a zero pack is one cursor move");
        var start = SurfaceSnowBudget.initial(11, 13, CELL, POLICY, 0);
        assertEquals(0, start.storedSweMm(), "a fresh cell starts as the zero pack");
        assertEquals(sliceBySlice(start, OPEN), run.state(), "field for field the state of the 440-slice replay");
        assertEquals(OPEN, run.dry(), "equal dry tallies: every tick before the origin is credited dry");
    }

    @Test void aSnowyPackIsReplayedSliceBySliceAndEndsInTheSameState() {
        var router = PrecipitationRouter.ledgerFromZero(5);
        var withSnow = new SurfaceSnowBudget.State(SurfaceSnowBudget.sourceIdentity(11, 13, CELL, POLICY.id()),
                0, 40, 40, 0, SurfaceSnowBudget.FRESH_SNOW_DENSITY_KG_M3, 0);
        var data = new SurfaceSnowSavedData();
        data.set(new java.util.LinkedHashMap<>(Map.of(CELL, withSnow)));
        var run = visitsToReady(data, routed(router, OPEN));
        assertTrue(run.visits() >= 2, "a real pack replays slice by slice until it has melted out; only then may the cursor jump");
        assertEquals(sliceBySlice(withSnow, OPEN), run.state());
        assertEquals(OPEN, run.dry());
    }

    @Test void theJumpIsBoundedByTheSegmentEndTheLimitAndTheRetainedHorizon() {
        var zero = SurfaceSnowBudget.initial(11, 13, CELL, POLICY, 0);
        assertEquals(440, SurfaceSnowService.dropSlices(zero, 0, OPEN, OPEN + 5, Long.MAX_VALUE));
        assertEquals(10, SurfaceSnowService.dropSlices(zero, 0, OPEN, 10 * SLICE + 5, Long.MAX_VALUE), "never past the limit");
        assertEquals(7, SurfaceSnowService.dropSlices(zero, 0, OPEN, OPEN, 7 * SLICE + 3), "never past the segment end");
        assertEquals(1, SurfaceSnowService.dropSlices(zero, 0, OPEN, OPEN, 1), "at least one slice");
        assertEquals(3, SurfaceSnowService.dropSlices(zero, 0, 2 * SLICE + 1, OPEN, Long.MAX_VALUE),
                "the slice that straddles the first retained tick is still dropped");
    }

    // ---- step 2: held chunks' cells first, and the timer ----

    @Test void selectCellsPutsTheDemandedCellsFirstWithoutDuplicatesAndAtMostThirtyTwo() {
        var demanded = new ArrayList<Integer>();
        for (int i = 100; i < 140; i++) demanded.add(i);
        demanded.add(100);
        var roundRobin = List.of(7, 105);
        var picked = SurfaceSnowService.selectCells(demanded, roundRobin, SurfaceSnowService.MAX_CELLS);
        assertTrue(picked.size() <= SurfaceSnowService.MAX_CELLS, "at most 32: " + picked.size());
        assertEquals(100, picked.get(0), "demanded cells come first");
        assertEquals(picked.size(), new LinkedHashSet<>(picked).size(), "no duplicates");
        assertTrue(picked.contains(7), "the round-robin cell keeps its room");
        assertTrue(picked.containsAll(List.of(100, 101, 102)));
        assertEquals(List.of(7, 105), SurfaceSnowService.selectCells(List.of(), roundRobin, 32), "no demand: the rotation alone");
    }

    @Test void theDemandSetIsBounded() {
        var wanted = new LinkedHashSet<Integer>();
        SurfaceSnowService.addDemand(wanted, new int[]{1, 2, 3, 4, 5}, 3);
        assertEquals(3, wanted.size());
        SurfaceSnowService.addDemand(wanted, new int[]{6}, 3);
        assertEquals(3, wanted.size(), "full: nothing more is added");
    }

    @Test void aRefusedChunkFailsOpenAtTheCapCountedFromItsFirstAdmissionRefusal() {
        var since = new WeakHashMap<Object, Long>();
        var chunk = new Object();
        int cap = SurfaceSnowProjectionService.MAX_PREPARE_RETRY_TICKS;
        // The first refusal (here an admission refusal, no readiness check yet) starts the timer; later refusals do not restart it.
        assertFalse(SurfaceSnowProjectionService.refusalExpired(since, chunk, 1_000));
        assertEquals(1_000L, since.get(chunk));
        assertFalse(SurfaceSnowProjectionService.refusalExpired(since, chunk, 1_000 + cap - 1));
        assertEquals(1_000L, since.get(chunk), "a later refusal never restarts the timer");
        assertTrue(SurfaceSnowProjectionService.refusalExpired(since, chunk, 1_000 + cap), "the cap is a real bound");
    }

    // ---- step 3: the ledger origin ----

    @Test void withoutAViewANewWorldsFreshCellIsReadyInOneVisitFromTheOrigin() {
        long horizon = SurfaceSnowService.dryHorizon(-1, OPEN);
        assertEquals(OPEN, horizon, "no view yet: the recorded origin stands in");
        var router = PrecipitationRouter.ledgerFromZero(5);
        var data = new SurfaceSnowSavedData();
        var run = visitsToReady(data, routed(router, horizon));
        assertEquals(1, run.visits());
        assertEquals(OPEN, run.state().nextWeatherTick());
    }

    @Test void aCellAtTheOriginWithAClosedSliceAbsentWaitsAndIsNeverCreditedDry() {
        var router = PrecipitationRouter.ledgerFromZero(5);
        var data = new SurfaceSnowSavedData();
        visitsToReady(data, routed(router, SurfaceSnowService.dryHorizon(-1, OPEN)));
        long later = OPEN + 3 * SLICE;
        var result = SurfaceSnowService.advance(data, SOURCE, later + 5, List.of(CELL),
                routed(router, SurfaceSnowService.dryHorizon(-1, OPEN)));
        assertEquals(0, result.drySubstitutedTicks(), "no slice at or after the origin is credited dry");
        assertEquals(OPEN, data.cells().get(CELL).nextWeatherTick(), "it waits for the ledger");
    }

    @Test void theHorizonIsTheLaterOfTheViewAndTheOriginAndAMissingOriginIsTodaysBehaviour() {
        assertEquals(OPEN + 1_200, SurfaceSnowService.dryHorizon(OPEN + 1_200, OPEN));
        assertEquals(OPEN, SurfaceSnowService.dryHorizon(100, OPEN));
        assertEquals(0, SurfaceSnowService.dryHorizon(-1, 0), "origin 0 and no view: the old horizon of 0");
        assertEquals(5_000, SurfaceSnowService.dryHorizon(5_000, 0));
    }

    @Test void theLedgerOriginRoundTripsAndAFileWithoutItReadsAsZero() {
        var data = new PrecipitationRouterSavedData();
        assertEquals(0, data.ledgerOriginTick(), "never recorded");
        assertFalse(((CompoundTag) PrecipitationRouterSavedData.CODEC.encodeStart(NbtOps.INSTANCE, data).getOrThrow())
                .contains("ledgerOriginTick"), "an unrecorded origin writes no field");
        data.setRouter(PrecipitationRouter.ledgerFromZero(5));
        data.setLedgerOriginTick(OPEN);
        var tag = PrecipitationRouterSavedData.CODEC.encodeStart(NbtOps.INSTANCE, data).getOrThrow();
        var back = PrecipitationRouterSavedData.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
        assertEquals(OPEN, back.ledgerOriginTick());
        assertTrue(back.persisted());
        // A file written before the field existed has no such key and reads as 0.
        var old = (CompoundTag) tag.copy();
        old.remove("ledgerOriginTick");
        assertEquals(0, PrecipitationRouterSavedData.CODEC.parse(NbtOps.INSTANCE, old).getOrThrow().ledgerOriginTick());
    }
}
