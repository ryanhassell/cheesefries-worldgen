package org.realisticworldgen.client;

import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.atmosphere.AtmosphereTimeline;
import org.realisticworldgen.planet.atmosphere.WindowCodec;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WeatherSilenceTimerTests {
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
