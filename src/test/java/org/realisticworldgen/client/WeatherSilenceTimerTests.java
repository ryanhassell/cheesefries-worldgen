package org.realisticworldgen.client;

import java.nio.ByteBuffer;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.source.AtmosphereCloudSource;
import org.realisticworldgen.planet.atmosphere.CellView;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;
import org.realisticworldgen.planet.atmosphere.WeatherSample;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.atmosphere.AtmosphereTimeline;
import org.realisticworldgen.planet.atmosphere.WindowCodec;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WeatherSilenceTimerTests {
    @Test void distantCoverAndRainUseTheSameHealthOnceDuringSilenceAndRecovery() {
        var feed = new HealthFeed();
        var source = new AtmosphereCloudSource(feed);
        point(0, 0);
        for (long tick = 0; tick <= 2620; tick++) {
            if (tick % 20 == 0) health.observe(tick);
            if (tick == 2420) point(tick, tick);
            feed.factor = health.factor(tick);
            if (tick == 2399) assertEquals(1.0 / 60, feed.factor, 1e-12);
            if (tick == 2421) assertEquals(.00007475, feed.factor, 1e-12);
            if (tick == 2620) assertEquals(1, feed.factor);
            for (double x : new double[]{0, 35, 80}) { // near, halfway through overlap, far
                var stack = new LayerStack();
                source.layers(x, 0, 63, stack);
                assertEquals(feed.factor, stack.lowCover, 1e-6);
                assertEquals(.5 * feed.factor, stack.midCover, 1e-6);
                assertEquals(.25 * feed.factor, stack.highCover, 1e-6);
                assertEquals((1 - Math.exp(-2)) * feed.factor, source.rainIntensity(x, 0), 1e-6);
            }
        }
    }

    private static final class HealthFeed implements AtmosphereCloudSource.Feed {
        double factor;
        public long sourceId() { return 847; }
        public double tick() { return 0; } // A held window must follow health even when weather time is stationary.
        public boolean ready() { return true; }
        public boolean nearExtent(double[] out) {
            out[0] = out[1] = -50;
            out[2] = out[3] = 50;
            out[4] = 10;
            return true;
        }
        public boolean sample(double x, double y, double z, double ground, WeatherSample out) {
            out.lowType = LayerStack.STRATOCUMULUS;
            out.cloudLow = 1;
            out.cloudMid = .5f;
            out.cloudHigh = .25f;
            out.rainIntensity = (float) (1 - Math.exp(-2));
            AtmosphereHealthFade.scale(out, factor);
            return true;
        }
        public boolean farAt(double x, double z, double[] out) {
            if (factor == 0) return false;
            out[0] = 1;
            out[1] = .25;
            out[2] = .5;
            out[3] = 2 * CloudGeometry.P0;
            out[4] = 60;
            out[5] = 63;
            return true;
        }
        public double farHealth() { return factor; }
        public double driftX() { return Double.NaN; }
        public double driftZ() { return Double.NaN; }
        public void cells(double x, double z, double r, java.util.List<CellView> out) {}
        public void steering(double x, double z, double[] out) {}
    }

    private final AtmosphereHealthFade health = new AtmosphereHealthFade();
    private final AtmosphereTimeline timeline = new AtmosphereTimeline();

    private void point(long game, long received) {
        var p = new WindowCodec.Point(847, 0, 0, new WindowCodec.Clock(game, 24000, 1),
                false, 1, .5f, 0, 1, false, 0, 0, 0, 0, 0);
        health.acceptPoint(timeline, received, WindowCodec.decodePoint(WindowCodec.encodePoint(p)));
    }

    private void window(long game, long received) {
        var b = ByteBuffer.allocate(WindowCodec.HEADER_BYTES + WindowCodec.NEAR_BYTES);
        b.put(0, (byte) WindowCodec.VERSION);
        b.putLong(6, 847).putLong(14, 240);
        b.putShort(30, (short) 32).putShort(32, (short) 32).putDouble(34, 512);
        b.putLong(50, game).putLong(58, 24000).putFloat(66, 1);
        health.acceptWindow(timeline, received, WindowCodec.decode(b.array()));
    }

    @Test void confirmationsCountEvenWhenTheyMatchThePredictedTick() {
        point(100, 100);
        for (long game = 100; game <= 2500; game++) {
            health.observe(game);
            assertEquals(Math.clamp((2500 - game) / 1200.0, 0, 1), health.factor(game), 1e-12);
        }
    }

    @Test void normalSyncCadenceFadesAndAHealthyPacketRampsBackOnce() {
        window(40, 40);
        for (long game = 41; game <= 2440; game++) {
            if (game % 20 == 0) health.observe(game);
            long confirmed = game - game % 20;
            assertEquals(Math.clamp((2440 - confirmed) / 1200.0, 0, 1), health.factor(game), 1e-12);
        }
        point(2441, 2441);
        assertEquals(0, health.factor(2441));
        window(2541, 2541);
        assertEquals(.5, health.factor(2541));
        assertEquals(1, health.factor(2641));
    }

    @Test void localTicksWithoutConfirmationCannotAgeAStalledServer() {
        point(100, 100);
        for (long game = 100; game <= 5000; game++) assertEquals(1, health.factor(game));
        health.observe(120);
        health.observe(120);
        health.observe(1300);
        assertEquals(1, health.factor(1300));
        health.observe(1900);
        assertEquals(.5, health.factor(1900));
        health.reset();
        health.observe(20);
        assertEquals(1, health.factor(20));
    }

    @Test void pointAndWindowStartSilenceFromTheirServerTimeAfterLocalPredictionRanAhead() {
        point(100, 4100);
        health.observe(1900);
        assertEquals(.5, health.factor(1900));
        health.reset();
        timeline.forget();
        window(200, 4200);
        health.observe(2000);
        assertEquals(.5, health.factor(2000));
    }

    @Test void duplicateAndRewoundConfirmationsNeverSubtractOrAddSpuriousSilence() {
        point(100, 100);
        health.observe(1900);
        health.observe(1900);
        health.observe(1000);
        assertEquals(.5, health.factor(1000));
        health.observe(1600);
        assertEquals(0, health.factor(1600));
    }

    @Test void aTimeCorrectionCannotStrandRecoveryOnTheOldPredictedClock() {
        for (boolean windowFirst : new boolean[]{false, true}) {
            health.reset();
            timeline.forget();
            point(100, 100);
            health.observe(2500);
            assertEquals(0, health.factor(2900));
            if (windowFirst) window(2501, 2901);
            else point(2501, 2901);
            double before = health.factor(2919);
            health.observe(2520);
            health.observe(2520);
            assertEquals(before, health.factor(2520), 1e-12);
            for (int i = 1; i <= 182; i++) {
                int game = 2520 + i;
                if (i % 20 == 1) point(game, game);
                if (i % 20 == 0) health.observe(game);
                double t = (18 + i) / 200.;
                assertEquals(t * t * (3 - 2 * t), health.factor(game), 1e-12);
            }
            health.observe(2400);
            assertEquals(1, health.factor(2400));
        }
    }

    @Test void aTimeCorrectionCannotReviveAFailedSky() {
        for (int code : new int[]{AtmosphereHealthFade.PAUSED_UNTIL_RESTART_CODE, AtmosphereHealthFade.FAILED_CODE}) {
            var packet = new WindowCodec.Point(847, code, 200, new WindowCodec.Clock(100, 24000, 1),
                    false, 1, .5f, 0, 1, false, 0, 0, 0, 0, 0);
            health.acceptPoint(timeline, 100, WindowCodec.decodePoint(WindowCodec.encodePoint(packet)));
            assertEquals(.5, health.factor(500));
            health.observe(120);
            assertEquals(.5, health.factor(120));
            assertEquals(0, health.factor(720));
            health.reset();
            timeline.forget();
            assertEquals(1, health.factor(0));
        }
    }
}
