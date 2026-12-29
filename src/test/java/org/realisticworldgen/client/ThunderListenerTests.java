package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.atmosphere.AtmosphereNow;
import org.realisticworldgen.planet.atmosphere.FlashEvent;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ThunderListenerTests {
    private static AtmosphereNow sky(long game, FlashEvent... events) {
        return new AtmosphereNow(true, 7, 1, game, game, 0, 1, 1, false, null, null, 0, 0,
                AtmosphereNow.Player.CALM, AtmosphereNow.Player.CALM, List.of(), List.of(events));
    }

    @Test void respawnInSameLevelDropsPendingPealAndDepartureBatchOnly() {
        for (long replacement : new long[]{121, 130}) {
            var thunder = new Thunder();
            var air = new Air.State();
            air.skyOpen = true;
            var old = new Object();
            var next = new Object();
            air.time = 100;
            var east = new FlashEvent(98, 515, 0, 0, true, false, 1);
            assertTrue(thunder.advance(air, sky(99, east), old).isEmpty());

            // New player in the same level, below the 2048-block jump gate.
            // Air runs before the camera refresh. That batch still belongs to the old player.
            air.time = replacement;
            air.x = 1800;
            var outgoing = sky(replacement - 1, new FlashEvent(replacement - 2, 1805, 0, 0, true, false, 2));
            assertTrue(thunder.advance(air, outgoing, next).isEmpty());
            assertTrue(thunder.advance(air, outgoing, next).isEmpty());

            // Same game time after a correction, but this flash belongs to the new camera.
            air.time++;
            var incoming = sky(replacement - 1, new FlashEvent(replacement - 1, 1795, 0, 0, true, false, 3));
            var played = thunder.advance(air, incoming, next);
            assertEquals(1, played.size());
            assertEquals(-1, played.getFirst().ux(), 1e-12);
            assertTrue(thunder.advance(air, incoming, next).isEmpty());
            air.time = Math.max(air.time, 130);
            assertTrue(thunder.advance(air, sky(air.time - 1), next).isEmpty());
        }
    }

    @Test void walkingWithTheSamePlayerKeepsDelayedThunder() {
        var thunder = new Thunder();
        var air = new Air.State();
        var player = new Object();
        air.skyOpen = true;
        air.time = 100;
        assertTrue(thunder.advance(air, sky(99, new FlashEvent(98, 515, 0, 0, true, false, 1)), player).isEmpty());
        air.x = 4;
        air.time = 129;
        assertTrue(thunder.advance(air, sky(128), player).isEmpty());
        air.time++;
        var played = thunder.advance(air, sky(129), player);
        assertEquals(1, played.size());
        assertEquals(StormAudioLaws.Peal.CLOSE, played.getFirst().peal());
        assertTrue(thunder.advance(air, sky(129), player).isEmpty());
    }
}
