package org.realisticworldgen.client.clouds.style.b;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import net.minecraft.client.CloudStatus;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.*;
import org.realisticworldgen.client.clouds.CloudOptionValues.CloudDetail;
import org.realisticworldgen.client.clouds.gpu.TileStore;
import org.realisticworldgen.client.clouds.style.a.StyleABackend;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PuffyReturnTests {
    private static final class Bank implements CloudSource, StyleABackend.Environment {
        int game;
        boolean fast;
        long id;
        public long sourceId() { return id; }
        public long geometrySeed() { return 847; }
        public double tick() { return Math.min(game, 570); }
        public boolean ready() { return true; }
        public boolean live() { return true; }
        public void cells(double x, double z, double r, List<CloudCell> out) {}
        public void steeringWind(double x, double z, int group, double[] out) {}
        public float rainIntensity(double x, double z) { return 0; }
        public void layers(double x, double z, double y, LayerStack s) {
            s.clear(y);
            if (x < 360 || x > 408 || z < 360 || z > 408) return;
            s.midCover = 1;
            s.midBaseY = game < 200 ? 304 : 308;
            s.midTopY = s.midBaseY + 40;
            s.nimbostratus = true;
        }
        public CloudSource source() { return this; }
        public SceneSnapshot.Drift drift(int group) { return SceneSnapshot.Drift.ZERO; }
        public double dayTime(float partial) { return 6000; }
        public GroundSnapshot ground(double x, double z) { return GroundSnapshot.EMPTY; }
        public double intro() { return 1; }
        public CloudDetail detail() { return fast || game < 100 ? CloudDetail.LOW : CloudDetail.MEDIUM; }
    }

    private record Buffer(long size) implements GpuBuffer {
        public int usage() { return USAGE_VERTEX | USAGE_COPY_DST; }
        public boolean isClosed() { return false; }
        public void close() {}
        public GpuBufferSlice.MappedView map(long offset, long length, boolean read, boolean write) {
            throw new UnsupportedOperationException();
        }
    }

    private static final TileStore.Gpu<GpuBuffer> GPU = new TileStore.Gpu<>() {
        public GpuBuffer create(String label, long capacity) { return new Buffer(capacity); }
        public void write(GpuBuffer buffer, byte[] data, int length) { assertTrue(length <= buffer.size()); }
        public void close(GpuBuffer buffer) { buffer.close(); }
    };

    @Test void fastWarmsTheReplacementWithoutRemeshingTheOutgoingPuffyDeck() throws ReflectiveOperationException {
        var field = CloudStyleRouter.class.getDeclaredField("SWITCH");
        field.setAccessible(true);
        var router = (CloudStyleSwitch<?>) field.get(null);
        var active = CloudStyleSwitch.class.getDeclaredField("active");
        var pending = CloudStyleSwitch.class.getDeclaredField("pending");
        var pendingStyle = CloudStyleSwitch.class.getDeclaredField("pendingStyle");
        for (var slot : List.of(active, pending, pendingStyle)) {
            slot.setAccessible(true);
            assertNull(slot.get(router));
        }
        double saved = CloudDistanceFade.fadeEnd();
        var sky = new Bank();
        sky.game = 120;
        sky.id = 84712;
        var store = new TileStore<GpuBuffer>();
        var up = new Matrix4f().perspective(1.3f, 1.5f, .1f, 4096).rotateX(-1.5708f);
        try (var puffy = new StyleBBackend(sky, Runnable::run); var evolved = new StyleABackend(sky)) {
            CloudDistanceFade.set(CloudDistanceFade.cloudEnd(8));
            active.set(router, puffy);
            for (int i = 0; i < 3; i++) {
                sky.fast = i > 0;
                pending.set(router, i == 1 ? evolved : null);
                pendingStyle.set(router, i == 1 ? CloudOptionValues.CloudStyle.VANILLA_EVOLVED : null);
                puffy.prepare(new CloudStyleRouter.Frame(0xffffff, sky.fast ? CloudStatus.FAST : CloudStatus.FANCY,
                        8, 384, 180, 384, sky.game, 0, 4096, up, store, null));
                // The last prepare has no replacement. The detail override must apply again.
                assertEquals(i == 2 ? CloudDetail.LOW : CloudDetail.MEDIUM, puffy.effectiveDetail());
            }
        } finally {
            active.set(router, null);
            pending.set(router, null);
            pendingStyle.set(router, null);
            store.clear(GPU);
            CloudDistanceFade.set(saved);
        }
    }

    @Test void aPendingUploadAtCloudsOffCannotLoseTheLastMapChange() {
        double saved = CloudDistanceFade.fadeEnd();
        try {
            double control = resume(102);
            assertTrue(Double.isFinite(control));
            assertEquals(control, resume(101), "the same bank must settle at the same height");
        } finally {
            CloudDistanceFade.set(saved);
        }
    }

    private static double resume(int off) {
        var sky = new Bank();
        sky.id = 84700 + off; // independent map histories, identical geometry
        var store = new TileStore<GpuBuffer>();
        var up = new Matrix4f().perspective(1.3f, 1.5f, .1f, 4096).rotateX(-1.5708f);
        try (var backend = new StyleBBackend(sky, Runnable::run)) {
            long settled = 0;
            for (int t = 0; t <= 810; t++) {
                // A detail switch queues a replacement. Disable clouds immediately or
                // let one more prepare upload it first. The bank rises while hidden.
                if (t == off) {
                    assertEquals(off == 101 ? 1 : 0, store.pending());
                    CloudDistanceFade.set(0);
                    t = 570;
                }
                sky.game = t;
                CloudDistanceFade.set(CloudDistanceFade.cloudEnd(8));
                store.drain(GPU, TileStore.BUDGET_LOW, t);
                backend.prepare(new CloudStyleRouter.Frame(0xffffff, CloudStatus.FANCY, 8, 384, 180, 384,
                        t, 0, 4096, up, store, null));
                store.evictUnseen(GPU, t);
                if (t == 720) settled = backend.mesher().voxelParts();
            }
            assertTrue(backend.mesher().mapMesher().mapHeightSteps() > 0);
            assertEquals(settled, backend.mesher().voxelParts(), "a held map must settle");
            assertFalse(backend.bodyDraws().isEmpty());
            assertEquals(0, store.pending());
            return backend.lowDeck(true).baseY();
        } finally {
            store.clear(GPU);
        }
    }
}
