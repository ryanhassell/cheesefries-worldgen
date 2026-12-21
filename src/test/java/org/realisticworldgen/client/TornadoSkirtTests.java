package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.TornadoSkirt.Surface;
import org.realisticworldgen.client.clouds.FunnelGeometry;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.atmosphere.*;

import static org.junit.jupiter.api.Assertions.*;

class TornadoSkirtTests {
    private static WeatherFrame frame(boolean contact, double reach, int step) {
        var grid = new AtmosGrid(1, 16, 512, 1, 8192, PlanetConfig.Topology.BOUNDED);
        var state = new AtmosState(step, 100, grid.count());
        var storm = new Tornado();
        storm.id = 17;
        storm.funnelReach = reach;
        storm.touchdown = contact;
        storm.v = storm.vPeak = 58;
        storm.baseY = 200;
        storm.life = 2400;
        storm.age = 800;
        storm.rc = 16;
        storm.stage = contact ? Tornado.Stage.MATURE : Tornado.Stage.FORMING;
        state.tornadoes.add(storm);
        return FrameQuantizer.build(state, new AtmosDiagnostics(grid.count()), grid, 847, 0, 0, 0);
    }

    @Test void reachingTheLastWireCodeBeforeTouchdownDoesNotLiftDirt() {
        var feed = new VortexFeed();
        var before = frame(false, .999, 1);
        feed.update(1, before, before, 0, 0, 100, WeatherSampler::vortices);
        var it = feed.items().getFirst();
        it.groundY = 64;
        assertEquals(1, it.reach);
        assertFalse(TornadoSkirt.contact(it));
        var after = frame(true, 1, 2);
        feed.update(2, before, after, 0, 0, 200, WeatherSampler::vortices);
        assertSame(it, feed.items().getFirst());
        assertTrue(TornadoSkirt.contact(it));
        it.reach = .95;
        assertFalse(TornadoSkirt.contact(it));
        it.reach = 1;
        it.touchdown = false;
        assertFalse(TornadoSkirt.contact(it));
    }

    @Test void noEstimatedFootOrWeakRopeCanPickUpDebris() {
        var it = new VortexFeed.Item();
        it.rc = 10;
        it.touchdown = true;
        it.alpha = it.reach = 1;
        assertFalse(TornadoSkirt.contact(it));
        it.groundY = 64;
        assertTrue(TornadoSkirt.contact(it));
        for (int src = 1; src <= 3; src++) {
            it.groundSrc = src;
            assertFalse(TornadoSkirt.contact(it));
        }
        it.groundSrc = 0;
        it.stage = FunnelGeometry.ROPE_STAGE;
        it.vmax = 20;
        assertFalse(TornadoSkirt.contact(it));
        it.vmax = 50;
        it.alpha = .29;
        assertFalse(TornadoSkirt.contact(it));
    }

    @Test void vegetationAndWaterUseTheirOwnSprites() {
        for (Surface s : Surface.values()) {
            assertEquals(s == Surface.WATER, TornadoSkirt.lifts(s, FunnelGeometry.KIND_WATERSPOUT));
            assertEquals(s != Surface.HARD, TornadoSkirt.lifts(s, FunnelGeometry.KIND_TORNADO));
            if (s != Surface.HARD) assertTrue(s.lift > 0 && s.lift <= 6 && s.size <= 1.4);
            if (s != Surface.GRASS && s != Surface.TREE) {
                for (int i = 3; i < 6; i++) assertTrue(s.piece(i) < 3);
            }
        }
        assertEquals(1, Surface.WATER.sprite);
        assertEquals(6, Surface.SNOW.sprite);
        assertFalse(Surface.WATER.bulk());
        assertFalse(Surface.MUD.bulk());
        assertTrue(Surface.MUD.speed < Surface.SOIL.speed && Surface.GRAVEL.lift < Surface.SAND.lift);
        assertEquals(3, Surface.TREE.piece(3));
        assertEquals(4, Surface.GRASS.piece(5));
    }

    @Test void reservedAttemptsNeverExceedFreeSlotsOrExpandTheBudget() {
        for (int room = 0; room <= 1000; room++) for (boolean reduced : new boolean[]{true, false}) {
            int near = Math.min(room, reduced ? 1 : 3);
            int available = Math.min(40, room - near);
            int skirt = TornadoSkirt.slots(available, reduced);
            assertTrue(skirt >= 0 && skirt <= available && skirt <= (reduced ? 1 : 2));
        }
        assertEquals(2, TornadoSkirt.slots(40, false));
        assertEquals(1, TornadoSkirt.slots(40, true));
    }

    @Test void ringFollowsVisibleFootAndContractsDuringRopeOut() {
        double r = TornadoSkirt.radius(80, 15, 1, .5);
        assertTrue(r > 18 && r < 27);
        assertEquals(.5 * r, TornadoSkirt.radius(80, 15, .5, .5), 1e-8);
        assertEquals(1, TornadoSkirt.radius(1, 1, .25, 0));
    }
}
