package org.realisticworldgen.client;

import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.atmosphere.AtmosphereTimeline;
import org.realisticworldgen.planet.atmosphere.WindowCodec;

import static org.junit.jupiter.api.Assertions.*;

class WeatherSourceHealthTests {
    private final AtmosphereTimeline timeline = new AtmosphereTimeline();
    private final AtmosphereHealthFade health = new AtmosphereHealthFade();

    private void window(long id, long game) {
        window(id, game, game);
    }

    private void window(long id, long game, long received) {
        window(id, game, received, 0);
    }

    private void window(long id, long game, long received, int originX) {
        // Smallest valid near-only v2 frame, no entities. Use the real wire decoder.
        var b = ByteBuffer.allocate(WindowCodec.HEADER_BYTES + WindowCodec.NEAR_BYTES);
        b.put(0, (byte) WindowCodec.VERSION);
        b.putLong(6, id).putLong(14, 1).putInt(22, originX);
        b.putShort(30, (short) 32).putShort(32, (short) 32).putDouble(34, 512);
        b.putLong(50, game).putLong(58, 100).putFloat(66, 1);
        health.acceptWindow(timeline, received, WindowCodec.decode(b.array()));
    }

    private void point(int source, int code, long game) {
        var p = new WindowCodec.Point(source, code, 1200, new WindowCodec.Clock(game, 555, 1),
                false, 1, .5f, 0, 1, false, 0, 0, 0, 0, 0);
        health.acceptPoint(timeline, game, WindowCodec.decodePoint(WindowCodec.encodePoint(p)));
    }

    @Test void distantRecenterCannotRestoreExpiredWeatherOrSkipRecovery() {
        window(847, 100);
        point(847, AtmosphereHealthFade.FAILED_CODE, 101);
        long generation = timeline.generation();
        window(847, 102, 102, 9); // New centre lies just beyond the 17-cell window.
        assertTrue(timeline.generation() > generation);
        assertEquals(0, health.factor(102));
        point(847, 0, 120);
        assertEquals(0, health.factor(120));
        window(847, 220, 220, 0);
        assertEquals(.5, health.factor(220), 1e-9);
        assertEquals(1, health.factor(320));
    }

    @Test void distantWindowAfterSilenceStartsNormalRecovery() {
        window(0, 100);
        health.observe(100);
        health.observe(2600);
        assertEquals(0, health.factor(2600));
        window(0, 2601, 2601, 9);
        assertEquals(0, health.factor(2601));
        assertEquals(.5, health.factor(2701), 1e-9);
        assertEquals(1, health.factor(2801));
    }

    @Test void unrelatedFailureDoesNotClearAHealthySky() {
        window(847, 100);
        point(999, AtmosphereHealthFade.FAILED_CODE, 101);
        assertEquals(847, timeline.sourceId());
        assertEquals(1, health.factor(101));
    }

    @Test void unrelatedRecoveryCannotReviveAFailedSource() {
        window(847, 100);
        point(847, AtmosphereHealthFade.FAILED_CODE, 101);
        point(999, 0, 102);
        assertEquals(0, health.factor(402));
        point(847, 0, 403);
        assertEquals(1, health.factor(703));
    }

    @Test void replacementFrameDoesNotInheritTheOldSourcesFailure() {
        window(847, 100);
        point(847, AtmosphereHealthFade.FAILED_CODE, 101);
        window(847, 102);
        assertEquals(0, health.factor(102));
        window(847 + (1L << 32), 103);
        assertEquals(1, health.factor(103));
    }

    @Test void aPointArrivingBeforeTheFirstWindowOnlyAffectsItsOwnSource() {
        point(999, AtmosphereHealthFade.FAILED_CODE, 100);
        window(847, 101);
        assertEquals(1, health.factor(101));
        point(847, AtmosphereHealthFade.FAILED_CODE, 102);
        assertEquals(0, health.factor(102));
    }

    @Test void zeroAndSignedLowBitsAreRealSourceIds() {
        window(0, 100);
        point(999, AtmosphereHealthFade.FAILED_CODE, 101);
        assertEquals(1, health.factor(101));
        window(0x7F00_0000_FFFF_FFFFL, 102);
        point(-1, AtmosphereHealthFade.PAUSED_UNTIL_RESTART_CODE, 103);
        assertEquals(0, health.factor(103));
    }

    @Test void silentCurrentSourceDoesNotRecoverFromDepartedWorld() {
        window(847, 100);
        window(999, 110);
        health.observe(110);
        health.observe(2600);
        assertEquals(0, health.factor(2600));
        window(847, 100, 2601);
        assertEquals(999, timeline.sourceId());
        assertEquals(0, health.factor(3000), "departed world is still silent");
        window(999, 3001);
        assertEquals(1, health.factor(3400));
    }

    @Test void rejectedOlderWindowDoesNotRestoreWeather() {
        window(847, 100);
        health.observe(100);
        health.observe(2600);
        assertEquals(0, health.factor(2600));
        window(847, 98, 2601);
        assertEquals(0, health.factor(3000), "delayed older copy is not a fresh update");
        window(847, 3001);
        assertEquals(1, health.factor(3400));
    }
}
