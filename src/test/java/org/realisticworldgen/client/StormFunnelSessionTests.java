package org.realisticworldgen.client;

import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

class StormFunnelSessionTests {
    @Test void changingWorldRetiresThePublishedVorticesBeforeTheNextRender() {
        // An old particle tick and a new reader must both see an empty feed
        // even if the next level has not submitted a single frame.
        var published = StormFunnelRenderer.feedItems();
        var stale = new VortexFeed.Item();
        stale.id = 83;
        published.add(stale);
        try {
            StormFunnelRenderer.forget();
            assertTrue(published.isEmpty());
            assertTrue(StormFunnelRenderer.feedItems().isEmpty());
            StormFunnelRenderer.forget();
            assertTrue(StormFunnelRenderer.feedItems().isEmpty());
        } finally {
            published.remove(stale);
        }
    }
}
