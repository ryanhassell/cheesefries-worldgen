package org.realisticworldgen.fabric;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereService.AtmosphereSnapshot;
import org.realisticworldgen.fabric.AtmosphereService.Health;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.StormDamagePolicy;
import org.realisticworldgen.planet.WeatherClock;
import org.realisticworldgen.planet.atmosphere.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.AtmosphereWeatherAdapter.*;

class LiveStormTimingTests {
    private static final long SOURCE = 847;
    private static final AtmosGrid GRID = AtmosGrid.of(new PlanetConfig(16384, 128, 32, .70, 1, .45, 63,
            PlanetConfig.Topology.BOUNDED, true));
    private double savedScale;
    private WeatherFrame a, b, ahead;
    private AtmosphereSnapshot published;

    @BeforeEach void prepare() {
        savedScale = AtmosMotion.scale();
        AtmosMotion.setPercent(100);
        a = frame(1, 0, SOURCE);
        b = frame(2, 50, SOURCE);
        ahead = frame(3, 75, SOURCE);
        published = snapshot(Health.RUNNING, a, b, ahead);
    }

    @AfterEach void restore() {
        AtmosMotion.set(savedScale);
    }

    // Calm background. The storm moves 10 m/s up to B and slows down in the run-ahead frame.
    private static WeatherFrame frame(long step, double x, long source) {
        var state = new AtmosState(step, 1, GRID.count());
        var d = new AtmosDiagnostics(GRID.count());
        var tornado = new Tornado();
        tornado.id = 7;
        tornado.stage = Tornado.Stage.MATURE;
        tornado.x = x;
        tornado.vx = step <= 2 ? 10 : 5;
        tornado.v = 38;
        tornado.rc = 10;
        tornado.life = 12000;
        tornado.age = 1000 + step * 100;
        tornado.baseY = 300;
        tornado.funnelReach = 1;
        tornado.touchdown = true;
        state.tornadoes.add(tornado);
        return FrameQuantizer.build(state, d, GRID, source, .25f, .5f, 0);
    }

    private static AtmosphereSnapshot snapshot(Health health, WeatherFrame a, WeatherFrame b, WeatherFrame ahead) {
        return new AtmosphereSnapshot(health, "fixture", a, b, ahead, 3, 100, 100, Long.MIN_VALUE,
                3, 0, 0, 0, 0, 0, 0, 0, null, null, null);
    }

    @Test void livePositionAdvancesWhileTheWorkerWaitsForTheNextBracket() {
        var state = AtmosphereScheduler.published(AtmosphereScheduler.State.start(3, 300), 100);
        for (int t = 100; t < 200; t++) {
            var input = new AtmosphereScheduler.Input(t, t, WeatherClock.Observation.NORMAL, t);
            assertEquals(AtmosphereScheduler.Kind.WAIT, AtmosphereScheduler.decide(state, input).action().kind());
            var storms = liveStorms(published, t);
            assertEquals((t - 100) * .5, storms.vortices(0, 0).getFirst().x, 1e-5);
        }
        assertEquals(100, published.targetWeatherTick());
    }

    @Test void aheadMatchesTheNextPublicationWithoutSteppingAtRollover() {
        var next = snapshot(Health.RUNNING, b, ahead, frame(4, 100, SOURCE));
        for (int t = 199; t <= 300; t++) {
            var storms = liveStorms(published, t);
            assertSame(t < 200 ? a : b, storms.a());
            assertSame(t < 200 ? b : ahead, storms.b());
            var storm = storms.vortices(0, 0).getFirst();
            assertEquals(t == 199 ? 49.5 : 50 + (t - 200) * .25, storm.x, 1e-5);
            if (t < 200) continue;
            var after = liveStorms(next, t).vortices(150, 0).getFirst();
            assertEquals(storm.cx, after.cx, 1e-5);
            assertEquals(storm.cz, after.cz, 1e-5);
        }
    }

    @Test void pointHoldsAtCoverageLimitsAndGameplayRequiresLiveFrames() {
        assertNull(liveStorms(null));
        assertNull(liveStorms(null, 150));
        assertNull(liveStorms(snapshot(Health.RUNNING, null, b, ahead), 150));
        for (var health : new Health[]{Health.CATCHING_UP, Health.PAUSED, Health.PAUSED_UNTIL_RESTART, Health.FAILED}) {
            var stale = snapshot(health, a, b, ahead);
            assertNull(liveStorms(stale, 150));
            assertNotNull(sampleAt(stale, 0, 64, 0, 63, 150, null));
        }
        for (int t : new int[]{99, 301, 50_000}) {
            assertNull(liveStorms(published, t));
            var point = framesAt(published, t);
            assertTrue(point.held());
            assertEquals(t < 100 ? 100 : 300, point.tick());
        }
        for (WeatherFrame other : new WeatherFrame[]{null, b, a, frame(3, 500, SOURCE + 1)}) {
            var s = snapshot(Health.RUNNING, a, b, other);
            assertNotNull(liveStorms(s, 200));
            assertNull(liveStorms(s, 201));
            assertSame(b, framesAt(s, 201).b());
            assertEquals(200, framesAt(s, 201).tick());
        }
    }

    @Test void pointPacketHoldsTheLastFrameButSendsTheLiveClockAndFailureAge() {
        var failed = snapshot(Health.FAILED, a, b, ahead);
        var clock = AtmospherePackets.clockOf(340, 50_000);
        var encoded = WindowCodec.encodePoint(AtmospherePackets.pointAt(failed, null, clock, 70, 65, 0, 63));
        var received = WindowCodec.decodePoint(encoded);
        var end = WeatherSampler.sample(b, ahead, 70, 65, 0, 63, 300, null, null);
        assertEquals(end.windX, received.windX());
        assertEquals(end.windZ, received.windZ());
        assertEquals(Health.FAILED.code, received.health());
        assertEquals(WindowCodec.MAX_STALE_TICKS, received.staleTicks());
        assertEquals(clock, received.clock());
    }

    @Test void damageAndPointSampleTheMovingCentreWithoutAddingTheVortexTwice() {
        for (int t : new int[]{100, 150, 199, 200, 250, 300}) {
            var storms = liveStorms(published, t);
            var v = storms.vortices(0, 0).getFirst();
            var centre = storms.sample(v.cx, 65, v.cz, 63, null);
            var point = AtmospherePackets.pointAt(published, null, AtmospherePackets.clockOf(t, t), v.cx, 65, v.cz, 63);
            assertEquals(centre.windX, point.windX());
            assertEquals(centre.windZ, point.windZ());
            var base = baseWind(centre, v.vx * v.presence, v.vz * v.presence);
            assertArrayEquals(new double[]{0, 0}, base, 1e-4, "spurious wind at " + t);
            double wind = StormDamagePolicy.tornadoWind(0, 10, v.vmax, v.radius, v.sense, v.presence,
                    v.vx, v.vz, base[0], base[1]);
            var atColumn = storms.sample(v.cx, 65, v.cz + 10, 63, null);
            assertEquals(Math.hypot(atColumn.windX, atColumn.windZ), wind, .001);
            assertTrue(StormDamagePolicy.scourProbability(wind) > 0);
        }
    }
}
