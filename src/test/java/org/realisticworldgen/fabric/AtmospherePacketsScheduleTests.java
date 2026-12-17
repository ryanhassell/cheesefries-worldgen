package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.atmosphere.WindowSchedule;
import org.realisticworldgen.planet.atmosphere.WindowSchedule.Plan;
import org.realisticworldgen.planet.atmosphere.WindowSchedule.State;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P2-2: when a player is sent a window and a point packet. */
class AtmospherePacketsScheduleTests {
    static final String DIM = "minecraft:overworld";
    static final long SOURCE = 99L;

    @Test
    void staggerIsInZeroToFortyForEveryHash() {
        boolean[] seen = new boolean[40];
        java.util.Random r = new java.util.Random(5);
        for (int i = 0; i < 20_000; i++) {
            int s = WindowSchedule.stagger(i % 2 == 0 ? r.nextInt() : new UUID(r.nextLong(), r.nextLong()).hashCode());
            assertTrue(s >= 0 && s < 40, "stagger " + s);
            seen[s] = true;
        }
        for (int h : new int[] {0, -1, 59, 60, -60, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            int s = WindowSchedule.stagger(h);
            assertTrue(s >= 0 && s < 40);
        }
        for (boolean b : seen) assertTrue(b, "the hash spreads players over the whole 40 ticks");
    }

    @Test
    void joinSendsTheWholeTripleAtOnceWithTheFarWindow() {
        State s = new State();
        Plan p = WindowSchedule.plan(s, DIM, SOURCE, 12, 1_000, 33, 0, 0);
        assertTrue(p.send() && p.resend() && p.far());
        assertEquals(Long.MIN_VALUE, p.minStep(), "every published frame goes");
        assertEquals(12, s.sentStep());
        // Nothing more until a newer frame is committed.
        assertFalse(WindowSchedule.plan(s, DIM, SOURCE, 12, 1_001, 33, 0, 0).send());
    }

    @Test
    void aNewFrameIsSentAfterTheStaggerAndOnlyThen() {
        State s = new State();
        WindowSchedule.plan(s, DIM, SOURCE, 12, 1_000, 40, 0, 0);
        // Frame 13 is committed at game tick 1,100 (seen on that tick).
        for (int t = 1_100; t < 1_140; t++) assertFalse(WindowSchedule.plan(s, DIM, SOURCE, 13, t, 40, 0, 0).send(), "t=" + t);
        Plan p = WindowSchedule.plan(s, DIM, SOURCE, 13, 1_140, 40, 0, 0);
        assertTrue(p.send());
        assertFalse(p.resend());
        assertEquals(13, p.minStep(), "only the frame the player lacks");
        assertEquals(13, s.sentStep());
        assertFalse(WindowSchedule.plan(s, DIM, SOURCE, 13, 1_141, 40, 0, 0).send());
    }

    @Test
    void theClientHoldsTheRunAheadFrameAtLeastFiftyTicksBeforeItIsNeeded() {
        // Frame k+2 is committed no later than t_k + COMMIT_DELAY when the worker keeps up (a 5-tick delay is modelled:
        // the real margin with a 60-tick stagger was 35 to 39); t_(k+1) = t_k + 100.
        final int commitDelay = 5;
        assertEquals(50, WindowSchedule.MIN_LEAD_TICKS);
        for (int stagger = 0; stagger < WindowSchedule.STAGGER_TICKS; stagger++) {
            State s = new State();
            long tk = 24_000;
            WindowSchedule.plan(s, DIM, SOURCE, 239, tk - 100, stagger, 0, 0);
            long sent = -1;
            for (long t = tk + commitDelay; t < tk + 100 && sent < 0; t++) {
                if (WindowSchedule.plan(s, DIM, SOURCE, 242, t, stagger, 0, 0).send()) sent = t;
            }
            assertTrue(sent >= 0, "sent within the step");
            assertTrue(tk + 100 - sent >= WindowSchedule.MIN_LEAD_TICKS,
                    "stagger " + stagger + " arrives " + (tk + 100 - sent) + " ticks early");
        }
    }

    @Test
    void teleportOver2048BlocksResendsTheTripleAndUnderDoesNot() {
        State s = new State();
        WindowSchedule.plan(s, DIM, SOURCE, 12, 1_000, 5, 100, -50);
        Plan under = WindowSchedule.plan(s, DIM, SOURCE, 12, 1_001, 5, 100 + 2_047, -50);
        assertFalse(under.send(), "2,047 blocks is a walk");
        Plan over = WindowSchedule.plan(s, DIM, SOURCE, 12, 1_002, 5, 100 + 2_049, -50);
        assertTrue(over.send() && over.resend() && over.far(), "2,049 blocks is a teleport");
        // Diagonal distance counts as distance.
        State d = new State();
        WindowSchedule.plan(d, DIM, SOURCE, 12, 1_000, 5, 0, 0);
        assertTrue(WindowSchedule.plan(d, DIM, SOURCE, 12, 1_001, 5, 1_500, 1_500).resend());
    }

    @Test
    void anUnservedLevelDropsTheStateSoReturningSendsTheTripleAgain() {
        java.util.Map<UUID, State> players = new java.util.HashMap<>();
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        players.put(a, new State());
        players.put(b, new State());
        players.put(other, new State());
        WindowSchedule.plan(players.get(a), DIM, SOURCE, 12, 1_000, 5, 0, 0);
        // Served: nothing is dropped, and the next plan is a staggered single frame, not a triple.
        assertEquals(0, WindowSchedule.dropUnserved(players, java.util.List.of(a, b), true));
        assertFalse(WindowSchedule.plan(players.get(a), DIM, SOURCE, 13, 1_010, 5, 0, 0).resend());
        // Not served (nether visit, authority flip): the listed players go, other levels' players stay.
        assertEquals(2, WindowSchedule.dropUnserved(players, java.util.List.of(a, b), false));
        assertFalse(players.containsKey(a) || players.containsKey(b));
        assertTrue(players.containsKey(other));
        // Back in the same dimension and source: a fresh state gets the whole triple.
        Plan back = WindowSchedule.plan(players.computeIfAbsent(a, k -> new State()), DIM, SOURCE, 14, 1_100, 5, 0, 0);
        assertTrue(back.send() && back.resend() && back.far() && back.minStep() == Long.MIN_VALUE);
        // The same holds for a state that went through reset() (respawn, world change).
        WindowSchedule.plan(players.get(a), DIM, SOURCE, 14, 1_101, 5, 0, 0);
        WindowSchedule.reset(players.get(a));
        Plan reset = WindowSchedule.plan(players.get(a), DIM, SOURCE, 14, 1_102, 5, 0, 0);
        assertTrue(reset.send() && reset.resend() && reset.far() && reset.minStep() == Long.MIN_VALUE);
        assertEquals(0, WindowSchedule.dropUnserved(new java.util.HashMap<>(), java.util.List.of(a), false));
    }

    @Test
    void aNewDimensionOrSourceOrAReconnectResendsTheTriple() {
        State s = new State();
        WindowSchedule.plan(s, DIM, SOURCE, 12, 1_000, 5, 0, 0);
        assertTrue(WindowSchedule.plan(s, "minecraft:the_nether", SOURCE, 12, 1_001, 5, 0, 0).resend());
        assertTrue(WindowSchedule.plan(s, "minecraft:the_nether", SOURCE + 1, 3, 1_002, 5, 0, 0).resend(),
                "a re-spin changes the source and the step may go backwards");
        WindowSchedule.reset(s);
        assertTrue(WindowSchedule.plan(s, "minecraft:the_nether", SOURCE + 1, 3, 1_003, 5, 0, 0).resend());
    }

    @Test
    void theFarWindowRidesOnEveryWindow() {
        State s = new State();
        WindowSchedule.plan(s, DIM, SOURCE, 0, 0, 0, 0, 0);
        int far = 0, windows = 0;
        long tick = 0;
        for (int step = 1; step <= 25; step++) {
            tick += 100;
            Plan p = WindowSchedule.plan(s, DIM, SOURCE, step, tick, 0, 0, 0);
            assertTrue(p.send());
            windows++;
            if (p.far()) far++;
            assertTrue(p.far(), "step " + step + ": the far window goes with every frame");
        }
        assertEquals(25, far);
        assertEquals(25, windows);
    }

    @Test
    void aCatchUpCannotFloodAConnection() {
        State s = new State();
        WindowSchedule.plan(s, DIM, SOURCE, 0, 0, 0, 0, 0);
        int sent = 0;
        // The worker commits a new step every tick for 200 ticks (fast catch-up steps).
        for (int t = 1; t <= 200; t++) if (WindowSchedule.plan(s, DIM, SOURCE, t, t, 0, 0, 0).send()) sent++;
        assertTrue(sent <= 200 / WindowSchedule.MIN_GAP_TICKS + 1, "sent " + sent);
        // A player who missed several steps is sent every frame it lacks at once (minStep).
        State g = new State();
        WindowSchedule.plan(g, DIM, SOURCE, 10, 0, 0, 0, 0);
        Plan p = null;
        for (int t = 1; t <= 30 && (p == null || !p.send()); t++) p = WindowSchedule.plan(g, DIM, SOURCE, 13, t, 0, 0, 0);
        assertEquals(11, p.minStep());
    }

    @Test
    void pointPacketsGoEveryTwentyTicksStaggeredByTheHash() {
        for (int hash : new int[] {0, 7, -13, 1_000_003}) {
            int due = 0;
            long first = -1, second = -1;
            for (long t = 5_000; t < 5_200; t++) {
                if (WindowSchedule.pointDue(t, hash)) {
                    due++;
                    if (first < 0) first = t;
                    else if (second < 0) second = t;
                }
            }
            assertEquals(10, due);
            assertEquals(20, second - first);
        }
        assertTrue(WindowSchedule.pointDue(40, 0) && !WindowSchedule.pointDue(41, 0));
        assertTrue(WindowSchedule.pointDue(37, 3));
    }

    @Test
    void theClockRateIsOneAcrossATwelveThousandTickJumpAndTheAnchorCarriesIt() {
        // A night's sleep: game time moves 1 tick, the weather clock 12,000. The rate must stay 1 (v1) and the jump travels
        // only through the anchor pair.
        var before = AtmospherePackets.clockOf(5_000, 100_000);
        var after = AtmospherePackets.clockOf(5_001, 112_001);
        assertEquals(1f, before.clockRate());
        assertEquals(1f, after.clockRate());
        var decoded = org.realisticworldgen.planet.atmosphere.WindowCodec.decodePoint(
                org.realisticworldgen.planet.atmosphere.WindowCodec.encodePoint(new org.realisticworldgen.planet.atmosphere
                        .WindowCodec.Point(1, 0, 0, after, true, 1f, 0f, 0f, 1f, true, 0f, 0f, 0f, 0, 0)));
        assertEquals(1f, decoded.clock().clockRate());
        assertEquals(12_000, decoded.clock().targetWeatherTick() - before.targetWeatherTick() - 1,
                "the anchor difference is the whole jump");
        assertEquals(5_001, decoded.clock().serverGameTime());
    }

    @Test
    void staleTicksCountFromTheStaleTickAndClamp() {
        assertEquals(0, AtmospherePackets.staleTicks(false, 100, 5_000), "not stale");
        assertEquals(0, AtmospherePackets.staleTicks(true, Long.MIN_VALUE, 5_000), "no stale tick recorded");
        assertEquals(900, AtmospherePackets.staleTicks(true, 4_100, 5_000));
        assertEquals(65_535, AtmospherePackets.staleTicks(true, 0, 5_000_000), "clamped to the u16");
        assertEquals(0, AtmospherePackets.staleTicks(true, 6_000, 5_000), "a stale tick in the future reads 0");
        assertEquals(0, AtmospherePackets.staleTicks(null, 5_000));
    }
}
