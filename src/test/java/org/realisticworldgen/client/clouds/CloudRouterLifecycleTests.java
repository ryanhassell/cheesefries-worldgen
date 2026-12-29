package org.realisticworldgen.client.clouds;

import net.minecraft.client.CloudStatus;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.StyleACloudEnvironment;
import org.realisticworldgen.client.clouds.gpu.CloudFrameValues;
import org.realisticworldgen.client.clouds.gpu.PackedTile;
import org.realisticworldgen.client.clouds.style.a.StyleABackend;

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

    @Test void aReturningSkyRenewsBothBackendsBeforeEvictingUnseenTiles() throws IOException {
        // Clouds Off skips prepare while game time advances. After 201 ticks, evicting first
        // strands clean map tiles without a GPU handle or a request to mesh them again.
        try (var in = CloudStyleRouter.class.getResourceAsStream("CloudStyleRouter.class")) {
            var method = ClassFile.of().parse(in.readAllBytes()).methods().stream()
                    .filter(m -> m.methodName().equalsString("prepare")).findFirst().orElseThrow();
            var calls = new java.util.ArrayList<String>();
            for (var op : method.code().orElseThrow()) {
                if (op instanceof InvokeInstruction call) {
                    switch (call.name().stringValue()) {
                        case "drain", "guardedBackend", "evictUnseen" -> calls.add(call.name().stringValue());
                    }
                }
            }
            assertEquals(java.util.List.of("drain", "guardedBackend", "guardedBackend", "evictUnseen"), calls);
        }
    }

    @Test void firstFrameAfterOffUsesTheCurrentDistanceEvenWhenGameTimeIsFrozen() {
        double saved = CloudDistanceFade.fadeEnd();
        try {
            for (int from : new int[]{2, 128}) {
                int target = 130 - from;
                CloudDistanceFade.set(CloudDistanceFade.cloudEnd(from));
                CloudStyleRouter.finishDistance(CloudStatus.FAST);
                CloudStyleRouter.finishDistance(CloudStatus.FANCY);
                CloudDistanceFade.advanceCloudDistance(target, 16_666_667);
                double moving = CloudDistanceFade.fadeEnd();
                assertTrue(moving > 32 && moving < 2048);

                CloudStyleRouter.finishDistance(CloudStatus.OFF);
                assertEquals(target, CloudDistanceFade.advanceCloudDistance(target, 12_000_000_000L));
                assertEquals(CloudDistanceFade.cloudEnd(target), CloudDistanceFade.fadeEnd());
                assertTrue(CloudDistanceFade.needsReplan(moving));
                assertFalse(CloudDistanceFade.needsReplan(CloudDistanceFade.fadeEnd()));
            }
        } finally {
            CloudDistanceFade.set(saved);
        }
    }

    @Test void levelSwapWithoutACloudPassRetiresTheBackendAndQueuedTiles() throws Exception {
        var store = CloudStyleRouter.store();
        var switchField = CloudStyleRouter.class.getDeclaredField("SWITCH");
        switchField.setAccessible(true);
        var router = (CloudStyleSwitch<?>) switchField.get(null);
        var active = CloudStyleSwitch.class.getDeclaredField("active");
        active.setAccessible(true);
        double saved = CloudDistanceFade.fadeEnd();
        try {
            var backend = new StyleABackend(new StyleACloudEnvironment());
            active.set(router, backend);
            store.offer(new PackedTile(42, new PackedTile.Faces(new byte[PackedFace.BYTES], null),
                    null, 0, 232, 0, 24, 8, 24));

            CloudStyleRouter.endFrame(); // same level, no prepare
            assertSame(backend, router.active());
            assertEquals(1, store.pending());
            set("clearTilesOnPrepare", true); // levelChanged with a prior level
            CloudStyleRouter.endFrame();
            assertNull(router.active());
            assertEquals(0, store.pending());
            assertTrue(CloudFadeStats.mapLine().isEmpty());

            store.offer(new PackedTile(43, null, null, 0, 232, 0, 24, 8, 24));
            CloudStyleRouter.endFrame();
            assertEquals(1, store.pending(), "do not retire the destination twice");
        } finally {
            CloudStyleRouter.forget();
            CloudDistanceFade.set(saved);
        }
    }

    @Test void closingADiagnosticOwnerOnlyUnregistersItsOwnCloudMap() {
        var old = new StyleABackend(new StyleACloudEnvironment());
        try (var current = new StyleABackend(new StyleACloudEnvironment())) {
            old.close();
            assertFalse(CloudFadeStats.mapLine().isEmpty());
        }
        assertTrue(CloudFadeStats.mapLine().isEmpty());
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
