package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.gpu.CloudFrameValues;

import static org.junit.jupiter.api.Assertions.*;

class CloudRouterLifecycleTests {
    private static void set(String name, Object value) throws ReflectiveOperationException {
        var field = CloudStyleRouter.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(null, value);
    }

    @Test void disconnectRetiresPublishedLightingEvenWhenTheNextWorldNeverDrawsClouds() throws Exception {
        double saved = CloudDistanceFade.fadeEnd();
        try {
            var storm = CloudFrameValues.of(new CloudFrameValues.Inputs(
                    18000, 1, 0, 0x112233, 45, 84, 63, 2048, 0, 2, 8, 1));
            set("lastValues", storm);
            set("lastCloudColor", 0x112233);
            CloudDistanceFade.setRenderDistance(24);
            assertSame(storm, CloudStyleRouter.frameValues());
            assertEquals(1, storm.whiteout);
            assertEquals(0x112233, CloudStyleRouter.lastCloudColor());

            CloudStyleRouter.forget();
            assertAll(() -> assertNull(CloudStyleRouter.frameValues()),
                    () -> assertEquals(-1, CloudStyleRouter.lastCloudColor()),
                    () -> assertEquals(0, CloudDistanceFade.fadeEnd()));
        } finally {
            CloudStyleRouter.forget();
            CloudDistanceFade.set(saved);
        }
    }
}
