package org.realisticworldgen.client.clouds;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudOptionValues.CloudDetail;
import org.realisticworldgen.client.clouds.CloudOptionValues.CloudStyle;
import org.realisticworldgen.client.clouds.gpu.TileStore;
import org.realisticworldgen.client.clouds.source.SceneFixtureSource;
import org.realisticworldgen.client.clouds.style.a.StyleABackend;
import org.realisticworldgen.client.clouds.style.b.StyleBBackend;
import org.realisticworldgen.client.clouds.style.c.StyleCBackend;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.client.clouds.CloudOptionValues.CloudStyle.*;

class CloudStyleSwitchTests {
    private final List<CloudStyle> closed = new ArrayList<>();
    private CloudStyleSwitch.Created<CloudStyle> volumetric = CloudStyleSwitch.Created.of(SOFT_VOLUMETRIC);
    private int volumetricRequests;
    private boolean ready;
    private int checks;
    private final CloudStyleSwitch<CloudStyle> router = new CloudStyleSwitch<>(new CloudStyleSwitch.Backends<>() {
        public CloudStyleSwitch.Created<CloudStyle> create(CloudStyle s) {
            if (s != SOFT_VOLUMETRIC) return CloudStyleSwitch.Created.of(s);
            volumetricRequests++;
            return volumetric;
        }
        public boolean nearReady(CloudStyle s) { checks++; return ready; }
        public String fallbackReason(CloudStyle s) { return null; }
        public void close(CloudStyle s) { closed.add(s); }
    });

    private void select(CloudStyle style, long ms) {
        router.update(new CloudStyleSwitch.Inputs(true, false, style, 1, ms, CloudStyleSwitch.Device.DISCRETE));
    }

    @Test void joinRendersPuffyUntilTheMarchAndItsFirstUploadAreReady() {
        volumetric = CloudStyleSwitch.Created.notYet();
        select(SOFT_VOLUMETRIC, 0);
        select(SOFT_VOLUMETRIC, 30_000);
        assertSame(PUFFY_VOXEL, router.active());
        assertNull(router.pending());
        assertEquals(1, router.switches());
        assertEquals(CloudOptionValues.Reason.PREPARING, router.status().reason());
        assertSame(PUFFY_VOXEL, router.status().effective());
        assertEquals("options.realistic_worldgen.cloudStyle.preparing", router.status().suffixKey());
        assertEquals("options.realistic_worldgen.cloudStyle.reason.preparing", router.status().reasonKey());
        assertNull(router.failure(SOFT_VOLUMETRIC));
        assertTrue(router.takeNotices().isEmpty());

        volumetric = CloudStyleSwitch.Created.of(SOFT_VOLUMETRIC);
        select(SOFT_VOLUMETRIC, 31_000);
        select(SOFT_VOLUMETRIC, 31_001);
        assertSame(SOFT_VOLUMETRIC, router.pending());
        assertSame(PUFFY_VOXEL, router.active());
        assertTrue(closed.isEmpty());
        ready = true;
        select(SOFT_VOLUMETRIC, 31_002);
        assertEquals(2, router.lastSwitchMillis());
        assertEquals(0, router.timedOut());
        assertSame(SOFT_VOLUMETRIC, router.active());
        assertEquals(List.of(PUFFY_VOXEL), closed);
        assertEquals(CloudOptionValues.Reason.NONE, router.status().reason());
    }

    @Test void switchingAwayCancelsTheRequestWithoutRetiringTheOldSky() {
        select(VANILLA_EVOLVED, 0);
        volumetric = CloudStyleSwitch.Created.notYet();
        select(SOFT_VOLUMETRIC, 1);
        assertSame(VANILLA_EVOLVED, router.active());
        assertEquals(CloudOptionValues.Reason.PREPARING, router.status().reason());
        select(VANILLA_EVOLVED, 2);
        volumetric = CloudStyleSwitch.Created.of(SOFT_VOLUMETRIC);
        select(VANILLA_EVOLVED, 3);
        assertEquals(1, volumetricRequests);
        assertNull(router.pending());
        assertTrue(closed.isEmpty());
        assertTrue(router.takeNotices().isEmpty());
        assertEquals(CloudOptionValues.Reason.NONE, router.status().reason());
    }

    @Test void integratedDeviceUsesEvolvedWhileCompilingAndFastCloudsStopPolling() {
        volumetric = CloudStyleSwitch.Created.notYet();
        var integrated = CloudStyleSwitch.Device.INTEGRATED;
        router.update(new CloudStyleSwitch.Inputs(true, false, SOFT_VOLUMETRIC, 1, 1, integrated));
        assertSame(VANILLA_EVOLVED, router.active());
        router.update(new CloudStyleSwitch.Inputs(true, true, SOFT_VOLUMETRIC, 1, 2, integrated));
        assertEquals(CloudOptionValues.Reason.FAST_CLOUDS, router.status().reason());
        assertEquals(1, volumetricRequests);
        assertTrue(router.takeNotices().isEmpty());
    }

    @Test void genuineCompileFailureIsHeldOnceAndCanBeRetried() {
        volumetric = CloudStyleSwitch.Created.notYet();
        select(SOFT_VOLUMETRIC, 0);
        volumetric = CloudStyleSwitch.Created.failed("invalid shader");
        select(SOFT_VOLUMETRIC, 1);
        select(SOFT_VOLUMETRIC, 2);
        assertEquals(2, volumetricRequests);
        assertEquals("invalid shader", router.failure(SOFT_VOLUMETRIC));
        assertEquals(CloudOptionValues.Reason.FALLBACK, router.status().reason());
        assertSame(PUFFY_VOXEL, router.active());
        assertEquals(1, router.takeNotices().size());
        volumetric = CloudStyleSwitch.Created.notYet();
        router.retry(SOFT_VOLUMETRIC);
        select(SOFT_VOLUMETRIC, 3);
        assertNull(router.failure(SOFT_VOLUMETRIC));
        assertEquals(CloudOptionValues.Reason.PREPARING, router.status().reason());
        assertTrue(router.takeNotices().isEmpty());
    }

    @Test void twoSecondsCannotPromoteAnUnreadyReplacement() {
        select(PUFFY_VOXEL, 0);
        select(VANILLA_EVOLVED, 0);
        // A first mesh arriving at tick 20 would be only 1/3 through its initial fade at the old deadline.
        select(VANILLA_EVOLVED, 2000);
        assertEquals(PUFFY_VOXEL, router.active());
        assertEquals(VANILLA_EVOLVED, router.pending());
        assertTrue(closed.isEmpty());
        ready = true;
        select(VANILLA_EVOLVED, 4000);
        assertEquals(VANILLA_EVOLVED, router.active());
        assertEquals(List.of(PUFFY_VOXEL), closed);
        assertEquals(2, checks);
    }

    @Test void offDuringStyleWarmupDoesNotRetireTheRequestedRenderer() {
        select(VANILLA_EVOLVED, 0);
        select(PUFFY_VOXEL, 100);
        router.pauseWarmup(350);
        select(PUFFY_VOXEL, 12_350);
        assertSame(PUFFY_VOXEL, router.pending());
        assertSame(VANILLA_EVOLVED, router.active());
        assertTrue(closed.isEmpty());
        ready = true;
        select(PUFFY_VOXEL, 12_400);
        assertSame(PUFFY_VOXEL, router.active());
        assertEquals(300, router.lastSwitchMillis());
        assertEquals(0, router.timedOut());
        assertTrue(router.takeNotices().isEmpty());
        assertEquals(List.of(VANILLA_EVOLVED), closed);
    }

    @Test void repeatedOffIntervalsCannotResetTheVisibleWarmupLimit() {
        select(VANILLA_EVOLVED, 0);
        select(SOFT_VOLUMETRIC, 0);
        router.pauseWarmup(4_000);
        select(SOFT_VOLUMETRIC, 24_000);
        router.pauseWarmup(29_000);
        select(SOFT_VOLUMETRIC, 49_999);
        select(SOFT_VOLUMETRIC, 50_998);
        assertSame(SOFT_VOLUMETRIC, router.pending());
        select(SOFT_VOLUMETRIC, 50_999);
        assertNull(router.pending());
        assertEquals(List.of(SOFT_VOLUMETRIC), closed);
        assertEquals(1, router.timedOut());
        assertEquals(1, router.takeNotices().size());
    }

    @Test void returningInAnotherWorldClosesBothStylesInsteadOfResuming() {
        select(VANILLA_EVOLVED, 0);
        select(PUFFY_VOXEL, 10);
        router.pauseWarmup(20);
        router.update(new CloudStyleSwitch.Inputs(true, false, SOFT_VOLUMETRIC, 2, 12_000,
                CloudStyleSwitch.Device.DISCRETE));
        assertTrue(router.takeTornDown());
        assertEquals(List.of(PUFFY_VOXEL, VANILLA_EVOLVED), closed);
        assertSame(SOFT_VOLUMETRIC, router.active());
        assertNull(router.pending());
        assertEquals(0, router.timedOut());
    }

    @Test void stalledWorkerIsRetiredWithoutDroppingTheCurrentSkyOrRestartingEveryFrame() {
        select(VANILLA_EVOLVED, 0);
        select(SOFT_VOLUMETRIC, 0);
        select(SOFT_VOLUMETRIC, CloudStyleSwitch.WARMUP_LIMIT_MILLIS);
        select(SOFT_VOLUMETRIC, 20_000);
        assertEquals(VANILLA_EVOLVED, router.active());
        assertNull(router.pending());
        assertEquals(List.of(SOFT_VOLUMETRIC), closed);
        assertEquals(1, router.takeNotices().size());
        router.retry(SOFT_VOLUMETRIC);
        select(SOFT_VOLUMETRIC, 20_001);
        ready = true;
        select(SOFT_VOLUMETRIC, 20_002);
        assertEquals(SOFT_VOLUMETRIC, router.active());
    }

    @Test void failureDuringDrawKeepsTargetUntilOutsidePassEvenWhenDisconnectIsNext() {
        select(VANILLA_EVOLVED, 0);
        assertEquals(VANILLA_EVOLVED, router.active());
        router.fail(router.active(), "during draw");
        assertTrue(closed.isEmpty());
        router.forget();
        assertEquals(List.of(VANILLA_EVOLVED), closed);
        router.forget();
        assertEquals(1, closed.size());
    }

    @Test void activeFailureDuringHandoverLetsTheReplacementStartLikeAJoin() {
        select(PUFFY_VOXEL, 0);
        select(VANILLA_EVOLVED, 1);
        router.fail(PUFFY_VOXEL, "old renderer failed");
        select(VANILLA_EVOLVED, 2);
        assertEquals(VANILLA_EVOLVED, router.active());
        assertNull(router.pending());
        assertEquals(List.of(PUFFY_VOXEL), closed);
    }

    @Test void missingWeatherWindowCannotMakeVolumetricCloudsReady() {
        try (var backend = new StyleCBackend(new Sky())) {
            assertFalse(backend.nearReady());
        }
    }

    @Test void evolvedWaitsForUploadsAndCanTakeOverWhilePaused() throws InterruptedException {
        var sky = new Sky();
        try (var backend = new StyleABackend(sky)) {
            warmUp(backend, sky);
            assertTrue(backend.drawsThisFrame() > 0);
        }
    }

    @Test void puffyWaitsForUploadsAndCanTakeOverWhilePaused() throws InterruptedException {
        var sky = new Sky();
        try (var backend = new StyleBBackend(sky)) {
            warmUp(backend, sky);
            assertTrue(backend.drawsThisFrame() > 0);
        }
    }

    @Test void closingEitherPausedStyleReleasesItsMeshesAndCancelsOnlyItsOwnUploads() throws InterruptedException {
        var store = new TileStore<GpuBuffer>();
        var sky = new Sky();
        sky.sky = new SceneFixtureSource(SceneFixtureSource.Scene.S3, true);
        var frame = new CloudStyleRouter.Frame(0, null, 16, 384, 90, 384, 0, 0, 1024, null, store, null);
        double saved = CloudDistanceFade.fadeEnd();
        try {
            CloudDistanceFade.setRenderDistance(6);
            for (boolean a : new boolean[]{true, false}) {
                try (CloudBackend active = a ? new StyleABackend(sky) : new StyleBBackend(sky)) {
                    long until = System.nanoTime() + 5_000_000_000L;
                    while (!active.nearReady() && System.nanoTime() < until) {
                        store.drain(GPU, TileStore.BUDGET_LOW, 0);
                        active.prepare(frame);
                        Thread.sleep(1);
                    }
                    assertTrue(active.nearReady());
                    assertEquals(0, store.pending());
                    var resident = store.entries();
                    assertFalse(resident.isEmpty());
                    try (CloudBackend pending = a ? new StyleBBackend(sky) : new StyleABackend(sky)) {
                        until = System.nanoTime() + 5_000_000_000L;
                        while (store.pending() == 0 && System.nanoTime() < until) {
                            pending.prepare(frame);
                            Thread.sleep(1);
                        }
                        assertTrue(store.pending() > 0);
                    }
                    assertEquals(0, store.pending(), "cancel before the next drain");
                    assertEquals(resident, store.entries(), "preserve the active sibling");
                }
                assertEquals(0, store.size(), "no game ticks elapsed during the handover");
                assertEquals(store.allocations(), store.frees());
            }
        } finally {
            store.clear(GPU);
            CloudDistanceFade.set(saved);
        }
    }

    // Exercise the shipping queue and both meshers with only the buffer writes stubbed. Hold game time at tick zero.
    private static void warmUp(CloudBackend backend, Sky sky) throws InterruptedException {
        var store = new TileStore<GpuBuffer>();
        double saved = CloudDistanceFade.fadeEnd();
        try {
            CloudDistanceFade.setRenderDistance(6);
            var frame = new CloudStyleRouter.Frame(0, null, 16, 384, 90, 384, 0, 0, 1024, null, store, null);
            assertFalse(backend.nearReady(), "worker has not started");
            backend.prepare(frame);
            assertFalse(backend.nearReady(), "an absent packet is not a clear sky");
            sky.sky = new SceneFixtureSource(SceneFixtureSource.Scene.S3, true);
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (store.pending() == 0 && System.nanoTime() < deadline) {
                backend.prepare(frame);
                assertFalse(backend.nearReady(), "no mesh is resident yet");
                Thread.sleep(1);
            }
            assertTrue(store.pending() > 0, "a frozen clock must not block the first mesh");
            while (!backend.nearReady() && System.nanoTime() < deadline) {
                store.drain(GPU, TileStore.BUDGET_LOW, 0);
                backend.prepare(frame);
                Thread.sleep(1);
            }
            assertTrue(backend.nearReady());
            assertEquals(0, store.pending());
            assertEquals(0, store.overBudgetUploads());
            long bytes = store.bytesWritten();
            assertTrue(bytes > 0);
            backend.prepare(frame);
            assertEquals(bytes, store.bytesWritten());
        } finally {
            store.clear(GPU);
            CloudDistanceFade.set(saved);
        }
    }

    private static class Sky implements StyleABackend.Environment {
        private CloudSource sky = SceneSnapshot.empty(new SceneSnapshot.View(384, 90, 384, 0, 6000, 192, 192,
                SceneSnapshot.Drift.ZERO, SceneSnapshot.Drift.ZERO, SceneSnapshot.Drift.ZERO), GroundSnapshot.EMPTY).asSource(0);
        public CloudSource source() { return sky; }
        public SceneSnapshot.Drift drift(int group) { return SceneSnapshot.Drift.ZERO; }
        public double dayTime(float partial) { return 6000; }
        public GroundSnapshot ground(double x, double z) { return GroundSnapshot.EMPTY; }
        public double intro() { return 1; }
        public CloudDetail detail() { return CloudDetail.LOW; }
    }

    private record Buffer(long size) implements GpuBuffer {
        public int usage() { return USAGE_VERTEX; }
        public boolean isClosed() { return false; }
        public void close() {}
        public GpuBufferSlice.MappedView map(long offset, long length, boolean read, boolean write) {
            throw new UnsupportedOperationException();
        }
    }

    private static final TileStore.Gpu<GpuBuffer> GPU = new TileStore.Gpu<>() {
        public GpuBuffer create(String label, long size) { return new Buffer(size); }
        public void write(GpuBuffer buffer, byte[] bytes, int length) { assertTrue(length <= buffer.size()); }
        public void close(GpuBuffer buffer) { buffer.close(); }
    };
}
