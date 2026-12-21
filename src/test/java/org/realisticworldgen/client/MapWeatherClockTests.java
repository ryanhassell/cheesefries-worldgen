package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.atlas.*;
import org.realisticworldgen.fabric.AtmosphereMapPackets.State;

import static org.junit.jupiter.api.Assertions.*;

class MapWeatherClockTests {
    private static final int SIDE = 16384;
    private final MapCamera camera = new MapCamera(MapProjection.wrapped(SIDE));
    private final PlanetAtmosphereLayer sky = new PlanetAtmosphereLayer();

    private MapRaster.Camera pose() {
        return MapRaster.Camera.of(camera, 63, MapRaster.Layer.RELIEF, MapStyle.defaults(), 4);
    }

    private State packet(int token, long tick, int age, boolean whole) {
        return new State(token, "test", tick, age, whole ? 0 : -4096, 0, whole ? SIDE : 1024, 16,
                new byte[16 * 16 * 3], new byte[0], new byte[0]);
    }

    @Test void regionalReplyAfterSleepRetiresOldGlobeEvenIfTheNewAnswerIsHeld() {
        var night = packet(1, 13000, 0, true);
        sky.receive(night, camera.surface(), 0);
        var painting = sky.terrainReading(pose(),null, "test", null, 1);
        assertSame(night, painting.data());
        var morning = packet(2, 24000, 10800, false);
        sky.receive(morning, camera.surface(), 2_000_000_000L);
        assertNull(sky.select(pose(), 2_000_000_001L));
        assertNull(sky.terrainReading(pose(),null, "test", null, 2_000_000_001L));
        camera.setMode(MapCamera.Mode.REGION, false);
        camera.zoomTo(512, false);
        camera.lookAt(8190, 0, false);
        assertNull(sky.request(pose(), 2_000_000_002L));
        camera.lookAt(-4096, 0, false);
        assertSame(morning, sky.request(pose(), 2_000_000_003L).data());
        var fresh = packet(3, 24040, 0, true);
        sky.receive(fresh, camera.surface(), 4_000_000_000L);
        camera.toggleView(false);
        assertSame(fresh, sky.select(pose(), 4_000_000_001L).data());
    }

    @Test void catchingUpAtAnUnchangedTargetExpiresTheHeldObservation() {
        var held = packet(1, 24000, 10800, true);
        sky.receive(held, camera.surface(), 0);
        assertSame(held, sky.select(pose(), 1).data());
        sky.receive(packet(2, 24000, 10501, false), camera.surface(), 2);
        assertSame(held, sky.select(pose(), 3).data());
        sky.receive(packet(3, 24000, 10500, false), camera.surface(), 4);
        assertNull(sky.select(pose(), 5));
    }

    @Test void normalHandOffKeepsTheOriginalLifetimeAndDoesNotRenewIt() {
        var full = packet(1, 100, 0, true);
        sky.receive(full, camera.surface(), 0);
        sky.receive(packet(2, 399, 0, false), camera.surface(), 14_950_000_000L);
        var prior = sky.select(pose(), 14_999_999_999L);
        assertSame(full, prior.data());
        assertEquals(0, prior.received());
        assertNull(sky.select(pose(), 15_000_000_000L));
        sky.reset();
        sky.receive(full, camera.surface(), 0);
        sky.receive(packet(3, 400, 0, false), camera.surface(), 1);
        assertNull(sky.select(pose(), 2));
    }
}
