package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.source.DebugSky;
import org.realisticworldgen.client.clouds.source.DebugSkySource;

import static org.junit.jupiter.api.Assertions.*;

class DebugSkySessionTests {
    @Test void aLevelChangeReleasesTheSyntheticDeckBeforeAnyNewFrame() {
        for (var mode : DebugSkySource.Mode.values()) {
            try {
                var deck = DebugSky.set(mode, 250, 5632.5, 1536.5, () -> 6000);
                assertSame(deck, DebugSky.current());
                CloudSources.forget();
                assertNull(DebugSky.current(), mode.name());
                assertEquals(0.0, CloudSources.intro(null));
            } finally {
                DebugSky.off();
            }
        }
    }

    @Test void disconnectDropsTheOverrideButSameLevelWeatherCleanupDoesNot() {
        try {
            var deck = DebugSky.set(DebugSkySource.Mode.RIGID, 250, 0, 0, () -> 6000);
            PlanetClient.clearWeatherSession();
            assertSame(deck, DebugSky.current());
            PlanetClient.clearSession(false);
            assertNull(DebugSky.current());
        } finally {
            DebugSky.off();
        }
    }
}
