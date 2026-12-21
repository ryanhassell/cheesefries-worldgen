package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.PlanetMapCloudOverlayPolicy.RequestGate;
import org.realisticworldgen.fabric.AtmosphereMapPackets.State;

import static org.junit.jupiter.api.Assertions.*;

class MapWeatherRequestTests {
    private final RequestGate gate = new RequestGate();
    private final Object session = new Object();

    @Test void reopeningBeforeTheServerCooldownEndsDoesNotRestartIt() {
        gate.sent(session, 0, true);
        for (int tick = 1; tick < 40; tick++)
            assertFalse(gate.due(session, tick, true, false));
        assertTrue(gate.due(session, 40, true, false));
    }

    @Test void compressedDeliveryGetsOneEarlyRetryForTheNewDestination() {
        gate.sent(session, 0, true);
        assertTrue(gate.due(session, 40, true, true));
        gate.sent(session, 40, true);
        // The first request reached the server at 25. The next arrived at
        // 41 and was discarded, so the new window has not been answered.
        assertFalse(gate.due(session, 79, false, true));
        assertTrue(gate.due(session, 80, false, true));
        gate.sent(session, 80, false);
        assertFalse(gate.due(session, 120, false, true));
        assertTrue(gate.due(session, 180, false, true));
        assertTrue(gate.due(session, 120, true, true));
    }

    @Test void answeredViewKeepsTheNormalRefreshInterval() {
        gate.sent(session, 0, true);
        assertFalse(gate.due(session, 40, false, false));
        assertTrue(gate.due(session, 100, false, false));
        gate.sent(session, 100, false);
        assertFalse(gate.due(session, 140, false, true));
        assertTrue(gate.due(session, 200, false, true));
    }

    @Test void lateFirstAnswerStillCountsAndCannotReplaceANewerAnswer() {
        gate.sent(session, 0, true);
        assertTrue(gate.due(session, 40, false, true));
        gate.sent(session, 40, false);
        var first = new State(1, "test", 13000, 0, 1280, -2500, 256, 16,
                new byte[16 * 16 * 3], new byte[0], new byte[0]);
        assertTrue(PlanetMapCloudOverlayPolicy.accept(false, "test", 0, 2, Long.MIN_VALUE, first));
        assertFalse(PlanetMapCloudOverlayPolicy.accept(false, "test", 2, 2, 13000, first));
        assertFalse(gate.due(session, 80, false, true));
    }

    @Test void reconnectAndClockResetDoNotInheritTheOldCooldown() {
        gate.sent(session, 100, true);
        assertFalse(gate.due(null, 105, true, false));
        assertFalse(gate.due(session, Long.MIN_VALUE, true, false));
        assertTrue(gate.due(new Object(), 105, true, false));
        assertTrue(gate.due(session, 1, true, false));
    }
}
