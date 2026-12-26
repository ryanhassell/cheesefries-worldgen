package org.realisticworldgen.fabric;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.VolcanoClock;
import org.realisticworldgen.planet.Volcanoes;

import static org.junit.jupiter.api.Assertions.*;

class VolcanoRimTests {
    private static VolcanoWorlds.World world(Volcanoes.Kind kind, double youth) {
        var e = new Volcanoes.Edifice(0, kind, Volcanoes.Setting.ARC, 0, 0, 0, 396, 129, 78,
                3.4, .92, .4, 30, 21, Volcanoes.OPEN, 0, .56, youth, .08, false, 0, 0, 100, 12345);
        return new VolcanoWorlds.World(12345, List.of(e), 0, 0, new VolcanoOverrides(),
                ignored -> new VolcanoWorlds.Summit(0, 180, 0));
    }

    @Test void oneWarningPerActualVolleyAtTheRealSweepOffset() {
        var world = world(Volcanoes.Kind.STRATO, .85);
        var e = world.edifice(0);
        var clock = world.clock(0);
        var cycle = clock.cycle(0);
        long start = cycle.start() + cycle.sleep() + cycle.restless();
        assertEquals(VolcanoClock.Style.STROMBOLIAN, cycle.style());
        var next = clock.burstAtOrAfter(start);
        int count = 0;
        for(long t = start - Math.floorMod(start - 11, 20); t < start + cycle.erupt() + 100; t += 20) {
            long shot = VolcanoUnrest.rimVolley(world, e, t);
            if(shot < 0) continue;
            assertNotNull(next);
            assertEquals(next.tick(), shot);
            assertTrue(shot - t >= 70 && shot - t < 90);
            assertNotNull(VolcanicBombs.shotAt(clock, world.view(e, shot), shot));
            next = clock.burstAtOrAfter(shot + 1);
            count++;
        }
        assertNull(next);
        assertTrue(count > 1);
    }

    @Test void overrideMustStillBeInForceAtTheShotAndUseTheOverrideBeat() {
        var world = world(Volcanoes.Kind.STRATO, .85);
        var e = world.edifice(0);
        for(int start = 0; start < 60; start++) {
            long shot = start + VolcanicBombs.gap(0, start, 0);
            long now = shot - 70 - Math.floorMod(shot - 70 - 11, 20);
            world.overrides().set(0, VolcanoClock.State.ERUPTING, start, shot);
            assertEquals(-1, VolcanoUnrest.rimVolley(world, e, now));
            world.overrides().set(0, VolcanoClock.State.ERUPTING, start, shot + 1);
            assertEquals(shot, VolcanoUnrest.rimVolley(world, e, now));
            assertNotNull(VolcanicBombs.shotAt(world.clock(0), world.view(e, shot), shot));
            assertEquals(-1, VolcanoUnrest.rimVolley(world, e, now - 20));
            assertEquals(-1, VolcanoUnrest.rimVolley(world, e, now + 20));
            world.overrides().clear(0);
            assertEquals(-1, VolcanoUnrest.rimVolley(world, e, now));
        }
    }

    @Test void noFalseBombSignalFromAStagedShowOrANonExplosiveState() {
        for(var kind : List.of(Volcanoes.Kind.STRATO, Volcanoes.Kind.SHIELD)) {
            for(double youth : new double[]{.1, .4, .85}) {
                var w = world(kind, youth);
                long shot = VolcanicBombs.gap(0, 0, 0);
                for(var state : VolcanoClock.State.values()) {
                    w.overrides().set(0, state, 0, shot + 1);
                    boolean throwsBombs = state == VolcanoClock.State.ERUPTING && kind == Volcanoes.Kind.STRATO && youth == .85;
                    assertEquals(throwsBombs ? shot : -1, VolcanoUnrest.rimVolley(w, w.edifice(0), shot - 70));
                }
            }
        }
    }

    @Test void quietAtRimFadedAtDistanceSilentBelowOrOutsideLaunchArea() {
        assertEquals(.18f, VolcanoUnrest.rimVolume(30, 20, 0));
        assertEquals(.09f, VolcanoUnrest.rimVolume(36, 0, 48));
        assertEquals(0f, VolcanoUnrest.rimVolume(0, -5, 0));
        assertEquals(0f, VolcanoUnrest.rimVolume(0, 72, 0));
        assertEquals(0f, VolcanoUnrest.rimVolume(16384, 0, 0));
        assertEquals(0f, VolcanoUnrest.rimVolume(-72, 0, 0));
    }
}
