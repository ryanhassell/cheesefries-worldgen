package org.realisticworldgen.client;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class LeafSurfaceStepTests {
    private static final double HOLD = LeafDrift.HOLD_BELOW_SURFACE;

    @Test void everyFlowLevelSettlesWithoutSnappingOrOvershooting() {
        var rng = new Random(243);
        for (int from = 1; from <= 9; from++) for (int to = 1; to <= 9; to++) {
            var s = LeafDrift.State.floating(0, 0, rng);
            double y = from / 9.0 - HOLD;
            var water = new LeafDrift.Sample(to / 9.0, .15, 0);
            double target = water.surface() - HOLD;
            for (int tick = 0; tick < 12; tick++) {
                double old = y;
                LeafDrift.step(s, y, water, rng);
                y += s.vy;
                assertEquals(LeafDrift.Mode.FLOAT, s.mode);
                assertTrue(Math.abs(s.vy) <= 1.0 / 9 + 1e-9);
                if (tick == 0 && from != to) assertNotEquals(target, y, 1e-9);
                assertTrue(y >= Math.min(old, target) - 1e-9 && y <= Math.max(old, target) + 1e-9);
                assertTrue(s.vx > 0);
            }
            assertEquals(target, y, 1e-9);
            assertEquals(0, s.vy, 1e-9);
        }
    }

    @Test void blockedMovesNeverAccumulateHeightDebtOrPushThroughRock() {
        var rng = new Random(847);
        for (boolean rising : new boolean[]{false, true}) {
            var s = LeafDrift.State.floating(0, 0, rng);
            s.snagged = true;
            s.snagHold = 80;
            double y = rising ? .18 : .85;
            var water = new LeafDrift.Sample(rising ? .95 : .125, .14, 0);
            var rock = rising ? Shapes.box(0, .5, 0, 1, 1, 1) : Shapes.box(0, 0, 0, 1, .5, 1);
            for (int t = 0; t < 32; t++) {
                LeafDrift.step(s, y, water, rng);
                var box = new AABB(.49, y, .49, .51, y + .02, .51);
                y += Shapes.collide(Direction.Axis.Y, box, List.of(rock), s.vy);
                assertTrue(rising ? y + .02 <= .500001 : y >= .499999);
                assertEquals(0, s.speed());
            }
            LeafDrift.step(s, y, water, rng);
            assertTrue(Math.abs(s.vy) <= 1.0 / 9);
            assertTrue(rising ? s.vy > 0 : s.vy < 0);
        }
    }

    @Test void aDropIntoAirKeepsTheCurrentAndARealLandingStillFloats() {
        var rng = new Random(12345);
        var s = LeafDrift.State.floating(0, 0, rng);
        s.vx = .15;
        LeafDrift.step(s, .855, new LeafDrift.Sample(.5, .15, 0), rng);
        assertTrue(s.vy < 0 && s.vy >= -1.0 / 9);
        LeafDrift.step(s, .75, LeafDrift.Sample.DRY, rng);
        assertEquals(LeafDrift.Mode.FALL, s.mode);
        assertEquals(.15, s.vx, 1e-9);
        assertEquals(0, s.vy);
        LeafDrift.step(s, .45, new LeafDrift.Sample(.5, .15, 0), rng);
        assertEquals(LeafDrift.Mode.FLOAT, s.mode);
        assertEquals(.48, .45 + s.vy, 1e-9);
        s.startSink();
        LeafDrift.step(s, .48, new LeafDrift.Sample(.9, .15, 0), rng);
        assertEquals(-LeafDrift.SINK_DROP, s.vy);
    }
}
