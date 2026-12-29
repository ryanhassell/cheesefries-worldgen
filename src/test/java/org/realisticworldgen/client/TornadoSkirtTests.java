package org.realisticworldgen.client;

import org.joml.Vector3f;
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

    @Test void clockCorrectionKeepsTheSameAirborneDebrisChargedUntilRemoval() {
        try {
            assertFalse(TornadoParticles.beginTick(60, true));
            assertTrue(TornadoParticles.beginTick(61, false));
            int[] first = TornadoParticles.counterFor(17);
            first[0] = 400;
            TornadoParticles.counterFor(18)[0] = 400;
            assertFalse(TornadoParticles.beginTick(61, false));
            assertFalse(TornadoParticles.beginTick(60, false));
            assertEquals(800, TornadoParticles.live());
            assertTrue(TornadoParticles.beginTick(61, false));
            assertSame(first, TornadoParticles.counterFor(17));
            first[0]--;
            assertEquals(799, TornadoParticles.live());
        } finally {
            TornadoParticles.beginTick(Long.MIN_VALUE, true);
        }
    }

    @Test void levelSwapAndParticleReloadStillDetachOldOwners() {
        try {
            TornadoParticles.beginTick(100, true);
            int[] before = TornadoParticles.counterFor(17);
            before[0]++;
            assertFalse(TornadoParticles.beginTick(100, true));
            assertEquals(0, TornadoParticles.live());
            int[] after = TornadoParticles.counterFor(17);
            after[0]++;
            before[0]--;
            assertEquals(1, TornadoParticles.live());
            TornadoParticles.clearCounters();
            assertEquals(0, TornadoParticles.live());
            assertNotSame(after, TornadoParticles.counterFor(17));
        } finally {
            TornadoParticles.beginTick(Long.MIN_VALUE, true);
        }
    }

    @Test void reachingTheLastWireCodeBeforeTouchdownDoesNotLiftDirt() {
        var feed = new VortexFeed();
        var before = frame(false, .999, 1);
        feed.update(1, before, before, 0, 0, 100, WeatherSampler::vortices);
        var it = feed.items().getFirst();
        it.groundY = 64;
        assertEquals(1, it.reach);
        assertEquals(0, TornadoSkirt.pickupAlpha(it, 1));
        var after = frame(true, 1, 2);
        feed.update(2, before, after, 0, 0, 200, WeatherSampler::vortices);
        assertSame(it, feed.items().getFirst());
        assertTrue(TornadoSkirt.pickupAlpha(it, 1) > 0);
        it.reach = .95;
        assertEquals(0, TornadoSkirt.pickupAlpha(it, 1));
        it.reach = 1;
        it.touchdown = false;
        assertEquals(0, TornadoSkirt.pickupAlpha(it, 1));
    }

    @Test void freshTouchdownWaitsForTheFunnelAfterConfirmedPacketSilence() {
        var health = new AtmosphereHealthFade();
        var timeline = new AtmosphereTimeline();
        for (int tick : new int[]{100, 2600}) {
            var point = new WindowCodec.Point(847, 0, 0, new WindowCodec.Clock(tick, tick, 1),
                    false, 1, .5f, 0, 1, false, 0, 0, 0, 0, 0);
            health.acceptPoint(timeline, tick, point);
            if (tick == 100) health.observe(2600);
        }
        var feed = new VortexFeed();
        var frame = frame(true, 1, 26);
        feed.update(2600, frame, frame, 0, 0, 2600, WeatherSampler::vortices);
        var it = feed.items().getFirst();
        it.groundY = 64;
        assertEquals(1, it.alpha);
        assertEquals(0, TornadoSkirt.pickupAlpha(it, health.factor(2601)));
        assertEquals(0, TornadoSkirt.pickupAlpha(it, health.factor(2672)));
        assertTrue(TornadoSkirt.pickupAlpha(it, health.factor(2673)) >= .3);
        assertEquals(.5, TornadoSkirt.pickupAlpha(it, health.factor(2700)));
        assertEquals(1, TornadoSkirt.pickupAlpha(it, health.factor(2800)));
    }

    @Test void noEstimatedFootOrWeakRopeCanPickUpDebris() {
        var it = new VortexFeed.Item();
        it.rc = 10;
        it.touchdown = true;
        it.alpha = it.reach = 1;
        assertEquals(0, TornadoSkirt.pickupAlpha(it, 1));
        it.groundY = 64;
        assertTrue(TornadoSkirt.pickupAlpha(it, 1) > 0);
        for (int src = 1; src <= 3; src++) {
            it.groundSrc = src;
            assertEquals(0, TornadoSkirt.pickupAlpha(it, 1));
        }
        it.groundSrc = 0;
        it.stage = FunnelGeometry.ROPE_STAGE;
        it.vmax = 20;
        assertEquals(0, TornadoSkirt.pickupAlpha(it, 1));
        it.vmax = 50;
        it.alpha = .29;
        assertEquals(0, TornadoSkirt.pickupAlpha(it, 1));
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

    @Test void respawnBetweenRendersCannotBringDebrisToDistantEyes() {
        var it = new VortexFeed.Item();
        it.ax = 64;
        it.az = -32;
        it.rc = 16;
        it.distance = 12; // last rendered camera, before the player was replaced
        var toward = new Vector3f(0, 0, 1);
        var away = new Vector3f(0, 0, -1);
        for (double factor : new double[]{1, .4}) {
            assertEquals(0, TornadoParticles.eyeSlots(it, 64, -192, toward, factor));
            assertEquals(-1, TornadoParticles.eyeSlots(it, 64, -192, away, factor));
            assertEquals(-1, TornadoParticles.eyeSlots(it, 320, -32, null, factor));
        }
    }

    @Test void debrisRespectsBothRangesWithoutChangingTheExistingEdges() {
        var it = new VortexFeed.Item();
        it.rc = 16;
        it.distance = 12;
        var away = new Vector3f(0, 0, -1);
        assertEquals(3, TornadoParticles.eyeSlots(it, 0, -88, away, 1));
        assertEquals(-1, TornadoParticles.eyeSlots(it, 0, -89, away, 1));
        assertEquals(1, TornadoParticles.eyeSlots(it, 93, 0, null, .4));
        assertEquals(0, TornadoParticles.eyeSlots(it, 94, 0, null, 1));
        assertEquals(0, TornadoParticles.eyeSlots(it, 0, -232, null, 1));
        it.distance = 160;
        assertEquals(0, TornadoParticles.eyeSlots(it, 0, -12, null, 1));
        assertEquals(-1, TornadoParticles.eyeSlots(it, 0, -12, away, 1));
        it.distance = 233;
        assertEquals(-1, TornadoParticles.eyeSlots(it, 0, -12, null, 1));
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
