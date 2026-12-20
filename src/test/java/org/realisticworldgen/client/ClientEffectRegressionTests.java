package org.realisticworldgen.client;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.wind.WispField;
import org.realisticworldgen.client.wind.WispPath;
import org.realisticworldgen.client.wind.WispSpawner;
import org.realisticworldgen.fabric.VolcanoQuakePayload.Quake;
import org.realisticworldgen.planet.Geysers;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ClientEffectRegressionTests {
    @Test void liveWindAndEquivalentFallbackProduceTheSameRibbon() {
        var s = new Air.State();
        s.localWeather = true;
        s.windX = .75; // 15 m/s
        var wind = WispRenderer.ribbonWind(s);
        assertEquals(.046875, wind.x(), 1e-9);
        assertEquals(9.0625, WispField.visualSpeed(wind.x()) * 20, 1e-9);
        assertEquals(.75, s.windX);
        s.localWeather = false;
        s.windX = wind.x();
        assertEquals(wind, WispRenderer.ribbonWind(s));
        s.localWeather = true;
        s.windX = .1; // 2 m/s
        assertTrue(WispSpawner.target(WispRenderer.ribbonWind(s).x()) < 2);
        s.windX = -1.2;
        s.windZ = 1.6;
        wind = WispRenderer.ribbonWind(s);
        assertEquals(-.045, wind.x(), 1e-9);
        assertEquals(.06, wind.z(), 1e-9);
        var field = new WispField(243);
        var path = new WispPath(243, 0, 0, 0, Math.hypot(wind.x(), wind.z()), 0);
        for (int tick = 1; tick <= 16; tick++) {
            field.advance(wind.x(), wind.z());
            assertTrue(path.step(field, wind.x(), wind.z(), 0, 0, 0, tick, 1, (x,y,z) -> false));
        }
        assertTrue(path.headX() < 0 && path.headZ() > 0);
        assertTrue(Math.hypot(path.headX(), path.headZ()) < 16);
    }

    @Test void atmosphericFogDoesNotSurveyTheFallbackTerrain() {
        var s = new Air.State();
        s.skyOpen = true;
        // No player or terrain. Reaching sampleTerrain would fail this test.
        AtmosphereFacade.forceForTest(true);
        try {
            for (long tick : new long[]{0, 20, 21, 200, 1}) {
                s.time = tick;
                assertEquals(0, LocalGroundMist.tick(s));
            }
        } finally {
            AtmosphereFacade.forceForTest(null);
            LocalGroundMist.forget();
        }
    }

    @Test void aCachedVentStopsDuringTheEruptionAsSoonAsItsBlockIsGone() {
        var vent = new BlockPos(12, 70, -39);
        var vents = new ArrayList<>(List.of(vent));
        long tick = 0;
        while (tick < Geysers.PERIOD_MAX && Geysers.erupting(12, 70, -39, tick) < .25) tick++;
        assertTrue(tick < Geysers.PERIOD_MAX);
        assertTrue(Geysers.erupting(12, 70, -39, tick + 2) > 0);
        var emissions = new ArrayList<Double>();
        GeyserJet.Jet jet = (pos, height) -> emissions.add(height);
        GeyserJet.drive(vents, tick, p -> true, jet);
        assertTrue(emissions.getFirst() >= 1);
        GeyserJet.drive(vents, tick + 1, p -> false, jet);
        assertTrue(vents.isEmpty());
        GeyserJet.drive(vents, tick + 2, p -> true, jet);
        assertEquals(1, emissions.size());
    }

    @Test void clippedQuakesReturnToThePlayersPitch() {
        for (float pitch : new float[]{-90, -89.9f, 0, 89.9f, 90}) {
            for (double scale : new double[]{0, .5, 1}) {
                assertEquals(pitch, shake(pitch, scale, 0), 1e-5);
            }
        }
        assertEquals(28, shake(10, 1, 18), 1e-5);
    }

    private static float shake(float pitch, double scale, float turn) {
        try {
            QuakeShake.start(new Quake(60, 1));
            for (int tick = 1; tick <= 60; tick++) {
                if (tick == 17) pitch += turn;
                pitch += QuakeShake.step(scale, pitch)[1];
                assertTrue(pitch >= -90 && pitch <= 90);
            }
            assertFalse(QuakeShake.running());
            assertEquals(0, QuakeShake.step(scale, pitch)[1]);
            return pitch;
        } finally {
            QuakeShake.forget();
        }
    }
}
