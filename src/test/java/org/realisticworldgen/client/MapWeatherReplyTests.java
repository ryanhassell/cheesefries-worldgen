package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.MapProjection;
import org.realisticworldgen.client.PlanetMapCloudOverlayPolicy.Replies;
import org.realisticworldgen.fabric.AtmosphereMapPackets.State;

import static org.junit.jupiter.api.Assertions.*;

class MapWeatherReplyTests {
    private static State packet(int token, String dimension, long tick, boolean wet) {
        byte[] layers = new byte[16 * 16 * 3];
        if (wet) layers[2] = (byte) 162;
        return new State(token, dimension, tick, 0, 0, 0, 8192, 16, layers, new byte[0], new byte[0]);
    }

    @Test void settingsReturnCannotReopenAnOldReplyEvenAfterSendingAgain() {
        var replies = new Replies(50);
        replies.enter("a");
        var old = packet(replies.next(), "a", 6000, true);
        assertTrue(replies.pending());
        replies.retire();
        assertFalse(replies.pending());
        assertFalse(replies.take(true, "a", null, old));
        assertFalse(replies.take(false, "a", null, old));
        var fresh = packet(replies.next(), "a", 7200, false);
        assertFalse(replies.take(false, "a", null, old));
        assertTrue(replies.take(false, "a", null, fresh));
        assertFalse(replies.take(false, "a", fresh, old));
        assertFalse(replies.pending());
    }

    @Test void lowerClockInSecondDimensionAndReturnToFirstAreIndependent() {
        var sky = new PlanetAtmosphereLayer();
        var surface = MapProjection.bounded(8192);
        var replies = new Replies(12);
        for (String dimension : new String[]{"a", "b", "a"}) {
            if (replies.enter(dimension)) sky.reset();
            assertNull(sky.latest());
            var fresh = packet(replies.next(), dimension, dimension.equals("b") ? 400 : 50000, false);
            assertTrue(replies.take(false, dimension, sky.latest(), fresh));
            sky.receive(fresh, surface, 1);
            assertFalse(replies.enter(dimension));
            assertFalse(replies.take(false, dimension, fresh, packet(replies.next(), dimension, 200, true)));
            assertFalse(replies.take(false, "other", fresh, packet(replies.next(), "other", 60000, true)));
        }
    }

    @Test void unansweredRoundTripAndReorderedRepliesCannotRestoreRain() {
        var replies = new Replies(100);
        replies.enter("a");
        var old = packet(replies.next(), "a", 500, true);
        replies.enter("b");
        replies.enter("a");
        assertFalse(replies.take(false, "a", null, old));
        var wet = packet(replies.next(), "a", 700, true);
        var dry = packet(replies.next(), "a", 800, false);
        assertTrue(replies.take(false, "a", null, dry));
        assertFalse(replies.take(false, "a", dry, wet));
        assertFalse(replies.take(false, "a", dry, dry));
        assertFalse(replies.pending());
    }
}
