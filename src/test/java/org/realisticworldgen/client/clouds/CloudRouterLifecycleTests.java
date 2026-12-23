package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.gpu.CloudFrameValues;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LoadInstruction;

import static org.junit.jupiter.api.Assertions.*;

class CloudRouterLifecycleTests {
    private static void set(String name, Object value) throws ReflectiveOperationException {
        var field = CloudStyleRouter.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(null, value);
    }

    @Test void routerAdvancesTheEdgeFromTheCloudRangeArgument() throws IOException {
        // buildFrame needs a live Minecraft camera. Check the compiled call that supplies the slider instead.
        try (var in = CloudStyleRouter.class.getResourceAsStream("CloudStyleRouter.class")) {
            var method = ClassFile.of().parse(in.readAllBytes()).methods().stream()
                    .filter(m -> m.methodName().equalsString("buildFrame")).findFirst().orElseThrow();
            int intSlot = -1, updates = 0;
            for (var op : method.code().orElseThrow()) {
                if (op instanceof LoadInstruction load && load.typeKind() == TypeKind.INT) intSlot = load.slot();
                if (op instanceof InvokeInstruction call) {
                    if (call.name().equalsString("advanceCloudDistance")) {
                        assertEquals(2, intSlot, "buildFrame(color, status, range, ...)");
                        updates++;
                    }
                    assertFalse(call.name().equalsString("advanceRenderDistance"));
                    intSlot = -1;
                }
            }
            assertEquals(1, updates);
        }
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
