package org.realisticworldgen.fabric;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.AtmosphereService.AtmosphereSnapshot;
import org.realisticworldgen.fabric.AtmosphereService.Health;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.atmosphere.*;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class ExpiredJoinTests {
    private static AtmosphereSnapshot snapshot(Health health, long since, WeatherFrame frame) {
        return new AtmosphereSnapshot(health, "", frame, frame, frame, 10, 3400, 1000, since,
                10, 0, 0, 0, 0, 0, 0, 0, null, null, null);
    }

    @Test void onlyPrimeAnExpiredFirstDeliveryToAPointCapablePeer() {
        var state = new WindowSchedule.State();
        for (var h : Health.values()) {
            var s = snapshot(h, 1000, null);
            assertFalse(AtmospherePackets.primeExpired(false, state, s, 2200));
            assertFalse(AtmospherePackets.primeExpired(true, state, s, 2199));
            assertEquals(s.stale(), AtmospherePackets.primeExpired(true, state, s, 2200));
        }
        var failed = snapshot(Health.FAILED, Long.MIN_VALUE, null);
        assertTrue(AtmospherePackets.primeExpired(true, state, failed, 3400));
        assertTrue(WindowSchedule.plan(state, "minecraft:overworld", 847, 10, 3400, 1, 0, 0).send());
        assertFalse(AtmospherePackets.primeExpired(true, state, failed, 3401));
        WindowSchedule.reset(state);
        assertTrue(AtmospherePackets.primeExpired(true, state, failed, 3402));
    }

    @Test void aWetHeldWindowCannotReviveSnowBeforeTheNextStaggeredPoint() {
        var grid = new AtmosGrid(1, 32, 512, 4, 16384, PlanetConfig.Topology.BOUNDED);
        var state = new AtmosState(10, 100, grid.count());
        var d = new AtmosDiagnostics(grid.count());
        Arrays.fill(state.ts, -9);
        Arrays.fill(state.ta, -20);
        Arrays.fill(d.tDay, -9);
        Arrays.fill(d.precip, .014f);
        Arrays.fill(d.hMeanY, 63);
        var frame = FrameQuantizer.build(state, d, grid, 847, .25f, .5f, 0);
        var paused = snapshot(Health.PAUSED, 1000, frame);
        var clock = AtmospherePackets.clockOf(3400, 3400);
        var probe = new AtmosphereTimeline.Probe(8, 64, 8, 63);
        var packet = WindowCodec.decode(WindowCodec.encode(WeatherFrame.packetWindow(frame, 16, 16), null, clock));
        assertFalse(WindowSchedule.pointDue(3400, 1));
        var t = new AtmosphereTimeline();
        var control = new AtmosphereTimeline();
        control.offerWindow(3400, packet);
        assertTrue(control.advance(3480, probe, probe).camera().snow() > .1f);
        if (AtmospherePackets.primeExpired(true, new WindowSchedule.State(), paused, 3400)) {
            var surface = new WeatherSampler.Surface() {
                public double windFactor(double x, double z, double heading, double y) {return 1;}
                public double groundMoisture(double x, double z) {return .5;}
                public double nearbyWater(double x, double z) {return 0;}
                public double skyView(double x, double z) {return 1;}
            };
            var point = AtmospherePackets.pointAt(paused, surface, clock, 8, 64, 8, 63);
            t.offerPoint(3400, WindowCodec.decodePoint(WindowCodec.encodePoint(point)));
        }
        t.offerWindow(3400, packet);
        for (int game = 3400; game < 3489; game++) {
            var now = t.advance(game, probe, probe);
            assertTrue(now.ready());
            assertEquals(0f, now.camera().snow());
            assertEquals(0f, now.feet().snow());
        }
    }
}
