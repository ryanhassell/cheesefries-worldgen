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
    private boolean ready;
    private int checks;
    private final CloudStyleSwitch<CloudStyle> router = new CloudStyleSwitch<>(new CloudStyleSwitch.Backends<>() {
        public CloudStyleSwitch.Created<CloudStyle> create(CloudStyle s) { return CloudStyleSwitch.Created.of(s); }
        public boolean nearReady(CloudStyle s) { checks++; return ready; }
        public String fallbackReason(CloudStyle s) { return null; }
        public void close(CloudStyle s) { closed.add(s); }
    });

    private void select(CloudStyle style, long ms) {
        router.update(new CloudStyleSwitch.Inputs(true, false, style, 1, ms, CloudStyleSwitch.Device.DISCRETE));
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
