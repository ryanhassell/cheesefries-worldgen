package org.realisticworldgen.client;

import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SkyEmitterTests {
    private static Air.State dawn(long tick) {
        var s = new Air.State();
        s.random = RandomSource.create(847);
        s.time = tick;
        s.timeOfDay = 0;
        s.season = .625F;
        s.skyOpen = true;
        s.sunY = .1;
        return s;
    }

    @Test void rollbackForgetsTheShowerAndRestartsTheAutumnDelay() {
        var s = dawn(100_000);
        var rainbow = new Rainbows();
        var skeins = new Skeins();
        assertEquals(0, skeins.want(s));
        s.rain = 1;
        rainbow.want(s);
        s.time++;
        s.rain = 0;
        assertEquals(RainbowGeometry.brightness(s.sunY) * Rainbows.RATE_SKY, rainbow.want(s));

        s.time = 0;
        assertEquals(0, rainbow.want(s));
        assertEquals(0, skeins.want(s));
        s.time = Skeins.SHORTEST - 1;
        assertEquals(0, skeins.want(s));
        s.time++;
        assertEquals(Skeins.BIRDS, skeins.want(s));
        assertEquals(0, skeins.want(s));
    }

    @Test void transferToALevelWithALaterClockAlsoStartsFresh() {
        var s = dawn(100);
        var first = new Object();
        var second = new Object();
        var rainbow = new Rainbows();
        var skeins = new Skeins();
        s.beginLevel(null, first);
        assertEquals(0, skeins.want(s));
        s.rain = 1;
        rainbow.want(s);
        s.rain = 0;
        s.time += Skeins.SHORTEST - 1;
        assertTrue(rainbow.want(s) > 0);
        s.beginLevel(first, second);
        assertEquals(0, rainbow.want(s));
        assertEquals(0, skeins.want(s));
        s.time++;
        assertEquals(0, skeins.want(s));
        s.time += Skeins.SHORTEST - 1;
        assertEquals(Skeins.BIRDS, skeins.want(s));
    }

    @Test void rainAtTheNewTimeStillStartsAFullAfterRainWindow() {
        var s = dawn(100_000);
        var rainbow = new Rainbows();
        rainbow.want(s);
        s.time = 0;
        s.rain = 1;
        rainbow.want(s);
        s.rain = 0;
        s.time = Rainbows.AFTER_RAIN - 1;
        assertTrue(rainbow.want(s) > 0);
        s.time++;
        assertEquals(0, rainbow.want(s));
    }

    @Test void skyAndSprayDivideTheSameRoundedAllocation() {
        var random = RandomSource.create(847);
        assertEquals(4, Rainbows.skyCount(random, 7, 1, 1));
        assertEquals(2, Rainbows.skyCount(random, 5, .5, .2));
        for (int i = 0; i <= 700; i++) {
            int patches = AirBudget.count(random, i / 100.0);
            assertEquals(patches, Rainbows.skyCount(random, patches, .75, 0));
            assertEquals(0, Rainbows.skyCount(random, patches, 0, 1));
            int sky = Rainbows.skyCount(random, patches, .75, 1);
            assertTrue(sky >= 0 && sky <= patches);
            assertTrue(Math.abs(sky - patches / 2.0) <= .5);
        }
    }
}
