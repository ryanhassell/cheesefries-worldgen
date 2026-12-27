package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CloudSourceCleanupTests {
    @Test void disconnectDropsTheSelectedFeedEvenWhenTheNextWorldNeverDrawsClouds() throws Exception {
        // No game or GPU. Seed the same feed selected by CloudSources.active on a planet.
        var selected = CloudSources.class.getDeclaredField("source");
        selected.setAccessible(true);
        try {
            selected.set(null, AtmosphereCloudFeed.source());
            assertTrue(CloudSources.atmosphereSelectedForGuard());
            PlanetClient.clearSession(false);
            assertFalse(CloudSources.atmosphereSelectedForGuard());
            assertNull(selected.get(null));
        } finally {
            selected.set(null, null);
        }
    }
}
