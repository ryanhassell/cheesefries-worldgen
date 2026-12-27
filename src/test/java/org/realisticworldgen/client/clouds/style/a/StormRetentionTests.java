package org.realisticworldgen.client.clouds.style.a;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.PackedFace;
import org.realisticworldgen.client.clouds.gpu.PackedTile;
import org.realisticworldgen.client.clouds.gpu.TileStore;
import org.realisticworldgen.client.clouds.gpu.TileTransform;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StormRetentionTests {
    private final StyleAObjects<ByteBuffer> objects = new StyleAObjects<>();
    private final TileStore<ByteBuffer> store = new TileStore<>();
    private final TileStore.Gpu<ByteBuffer> gpu = new TileStore.Gpu<>() {
        public ByteBuffer create(String label, long bytes) {
            return ByteBuffer.allocate(Math.toIntExact(bytes)).order(ByteOrder.LITTLE_ENDIAN);
        }
        public void write(ByteBuffer buffer, byte[] data, int length) { buffer.put(0, data, 0, length); }
        public void close(ByteBuffer buffer) {}
    };

    private static StyleAPart part(double tick, int width, int depth, double base, double vx, boolean tower) {
        int nx = tower ? width : 13, nz = tower ? depth : 7;
        double cx = tick * .06, x = cx - (tower ? 312 : 192), z = tower ? 104 : 128;
        double y = tower ? base : base - 8;
        var faces = new PackedFace.Builder();
        for (int i = 0; i < nx; i++) for (int j = 0; j < nz; j++)
            faces.add(i, 0, j, TileTransform.DOWN, false, 0, 0x888888);
        var mesh = new PackedTile(0, PackedTile.Faces.of(faces.pack()), null, x, y, z, 24, 8, 24);
        return new StyleAPart(tower ? StyleAPart.STORM : StyleAPart.STORM_FOOT, mesh, 1, nx * nz, null,
                x, y, z, x + 24 * nx, y + 8, z + 24 * nz, tower, !tower, cx, 320, vx, 0, tick);
    }

    private void submit(double tick, int nx, int nz, double base, double vx) {
        objects.accept(new StyleABuild(1, List.of(part(tick, nx, nz, base, vx, true),
                part(tick, nx, nz, base, vx, false)), 0), store, gpu);
    }

    private int drain(double tick) {
        return store.drain(gpu, TileStore.BUDGET_LOW, (long) tick);
    }

    private List<StyleAObjects.Draw<ByteBuffer>> frame(double tick) {
        var view = new StyleAObjects.View(0, 142, 0, tick, (long) tick, null, null, null, 512, 512, 1, null);
        return objects.frame(view, store, gpu);
    }

    @Test void oneQuietCaptureKeepsMovingThenRefreshesWithOneSharedBase() {
        objects.live(true);
        submit(0, 31, 19, 232, .06);
        assertEquals(2, drain(0));
        var initial = frame(0);
        submit(79.82, 32, 19, 230, .06);
        assertEquals(0, drain(80));
        for (int tick = 80; tick < 160; tick++) {
            var draws = frame(tick);
            assertEquals(2, draws.size());
            for (var d : draws) {
                var old = initial.stream().filter(p -> p.handle() == d.handle()).findFirst().orElseThrow();
                assertEquals(old.model().m30() + tick * .06, d.model().m30(), .001);
                assertEquals(1, StyleAObjects.presence(d));
            }
        }
        submit(160.28, 34, 20, 228, .06);
        assertEquals(2, drain(160));
        assertEquals(2, frame(160).size());
        double last = 90;
        for (int tick = 161; tick <= 239; tick++) {
            var draws = frame(tick);
            if (tick == 190) assertEquals(4, draws.size());
            double join = draws.getFirst().model().m31() + (draws.getFirst().kind() == StyleAPart.STORM ? 0 : 8);
            assertTrue(join <= last && last - join < .08);
            for (var d : draws) assertEquals(join, d.model().m31() + (d.kind() == StyleAPart.STORM ? 0 : 8), .001);
            last = join;
        }
        assertEquals(86, last, .001);
        assertEquals(2, store.size());
        assertEquals(0, objects.droppedLive());
    }

    @Test void matureAnvilCrossingTenPercentOnOneAxisDoesNotSwitchAtOnce() {
        objects.live(true);
        submit(0, 28, 19, 234, .06);
        drain(0);
        frame(0);
        submit(80, 31, 19, 232, .06);
        assertEquals(2, drain(80));
        frame(80);
        var mid = frame(110);
        assertEquals(4, mid.size());
        for (var d : mid) {
            assertEquals(.5, StyleAObjects.presence(d));
            assertEquals(24, d.model().m00());
        }
    }

    @Test void windChangeOrMissingShelfBypassesRetention() {
        objects.live(true);
        submit(0, 31, 19, 232, .06);
        drain(0);
        frame(0);
        submit(80, 32, 19, 231, -.06);
        assertEquals(2, drain(80));
        frame(80);
        frame(150);
        objects.accept(new StyleABuild(1, List.of(part(160, 32, 19, 230, -.06, true)), 0), store, gpu);
        assertEquals(1, drain(160));
        frame(160);
        assertEquals(1, frame(230).size());
    }

    @Test void retainedPairCanExpireAndReturnWithoutJumpOrDroppedReplacement() {
        objects.live(true);
        submit(0, 31, 19, 232, .06);
        drain(0);
        frame(0);
        submit(80, 32, 19, 230, .06);
        assertEquals(0, drain(80));
        frame(90);
        objects.expire(1, store, gpu);
        var before = frame(100);
        submit(100, 33, 19, 229, .06);
        assertEquals(2, drain(100));
        var after = frame(100);
        assertEquals(before.size(), after.size());
        for (var d : after) {
            var old = before.stream().filter(p -> p.handle() == d.handle()).findFirst().orElseThrow();
            assertEquals(old.model(), d.model());
            assertEquals(old.upper(), d.upper());
        }
        frame(179);
        submit(180, 34, 19, 228, .06);
        assertEquals(0, objects.droppedLive());
        drain(180);
        frame(180);
        objects.expire(1, store, gpu);
        assertTrue(frame(241).isEmpty());
        assertEquals(0, store.size());
    }

    private List<StyleAObjects.Draw<ByteBuffer>> projected(double tick, double x, double y, double intro, boolean rims) {
        var vp = new org.joml.Matrix4f().scaling(.001f, .004f, .001f);
        var view = new StyleAObjects.View(x, y, 0, tick, (long) tick, null, null, null, 1024, 1024, intro, vp);
        return objects.frame(view, store, gpu, rims ? new ArrayList<>() : null);
    }

    @Test void departingFootDoesNotQualifyAsAStandaloneTower() {
        objects.live(true);
        submit(0, 28, 19, 234, .06);
        drain(0);
        frame(0);
        objects.accept(new StyleABuild(1, List.of(part(80, 28, 19, 238, .06, true)), 0), store, gpu);
        drain(80);
        frame(80);
        var towers = projected(110, 0, 142, 1, false).stream()
                .filter(d -> d.kind() == StyleAPart.STORM).toList();
        assertEquals(2, towers.size());
        for (var d : towers) assertEquals(d.complement() ? 92 : 96, d.model().m31(), 1e-5);
        assertNull(objects.blend());
    }

    private void swap(int width) {
        objects.live(true);
        submit(0, 28, 19, 234, .06);
        drain(0);
        frame(0);
        submit(79.82, width, 19, 232, .06);
        assertEquals(2, drain(80));
        projected(80, 0, 142, 1, false);
        assertNull(objects.blend());
    }

    @Test void closeHandoverPreservesDirectFallbackAndReleasesOnTime() {
        swap(31);
        for (int i = 1; i < 60; i++) {
            var direct = projected(80 + i, 0, 142, 1, false);
            var mix = objects.blend();
            assertNotNull(mix);
            assertTrue(mix.handover);
            assertEquals(2, mix.before.size());
            assertEquals(2, mix.after.size());
            assertEquals(4, direct.size());
            for (var d : direct) {
                assertTrue((d.complement() ? mix.before : mix.after).contains(d));
                assertEquals(i / 60., d.alpha(), 1. / 64);
                assertEquals(i / 60., mix.fraction, 1e-6);
                assertEquals(1, d.upper());
            }
        }
        assertEquals(2, projected(140, 0, 142, 1, false).size());
        assertNull(objects.blend());
        assertEquals(2, store.size());
    }

    @Test void distanceIntroRimsRetirementAndConcurrentStormsKeepOriginalDraws() {
        swap(31);
        projected(105, 550, 142, 1, false);
        assertNull(objects.blend());
        projected(106, 0, 230, 1, false);
        assertNull(objects.blend());
        projected(107, 0, 142, .9, false);
        assertNull(objects.blend());
        projected(108, 0, 142, 1, true);
        assertNull(objects.blend());
        projected(109, 0, 142, 1, false);
        assertNotNull(objects.blend());
        objects.accept(new StyleABuild(2, List.of(part(109, 28, 19, 236, .06, true)), 0), store, gpu);
        drain(109);
        assertEquals(5, projected(110, 0, 142, 1, false).size());
        assertNull(objects.blend());
        objects.expire(1, store, gpu);
        projected(115, 0, 142, 1, false);
        assertNull(objects.blend());
    }

    @Test void broadAnvilAvoidsRepeatedFullScreenCaptures() {
        swap(35);
        assertEquals(4, projected(110, 0, 142, 1, false).size());
        assertNull(objects.blend());
    }

    @Test void clipAcrossTheEyeKeepsSkyAndRejectsOversizedResolve() {
        var vp = new org.joml.Matrix4f().perspective(1.3f, 1.7f, .05f, 1000f);
        var view = new StyleAObjects.View(0, 0, 0, 0, 0, null, null, null, 1024, 1024, 1, vp);
        var mix = new StyleAObjects.Blend<>(1, .5f, true);
        mix.include(view, new double[]{-340, 80, -400, 260, 175, 8});
        var crop = mix.crop(1440, 840);
        assertTrue(mix.withinBudget(crop));
        assertEquals(448, crop.targetHeight());
        assertEquals(840, crop.y() + crop.height());
        assertTrue(crop.y() > 0);
        assertTrue(mix.withinBudget(mix.crop(1920, 1080)));
        assertFalse(mix.withinBudget(mix.crop(3840, 2160)));
        mix.include(view, new double[]{-128, -128, -128, 128, 128, 128});
        assertFalse(mix.withinBudget(mix.crop(1440, 840)));
    }

    @Test void recordedLateralSwapAdvancesContinuouslyAcrossDoubleRankSteps() {
        // Capture 005 -> 006, 672x456 to 744x456. The direct shader still
        // steps by 1/64, but the two physical layers can use the actual clock.
        swap(31);
        for (int step = 4; step < 240; ++step) {
            double elapsed = step * .25;
            var direct = projected(80 + elapsed, 0, 142, 1, false);
            var mix = objects.blend();
            assertEquals(elapsed / 60, mix.fraction, 1e-6);
            for (var d : direct) assertEquals(Math.floor(elapsed * 64 / 60) / 64, d.alpha());
        }
        projected(140, 0, 142, 1, false);
        assertNull(objects.blend());
    }

    @Test void separateCloudDepthBypassesOnlyTheMatureResolve() {
        swap(31);
        assertEquals(4, projected(110, 0, 142, 1, false).size());
        var mature = objects.blend();
        var crop = mature.crop(1440, 840);
        assertTrue(StyleABackend.canResolve(mature, crop, false));
        assertFalse(StyleABackend.canResolve(mature, crop, true));
        var oversized = new StyleAObjects.Crop(0, 0, 3840, 2160, 1280, 448);
        assertFalse(StyleABackend.canResolve(mature, oversized, false));
        var growth = new StyleAObjects.Blend<>(1, .5f);
        assertTrue(StyleABackend.canResolve(growth, growth.crop(3840, 2160), true));
    }

    @Test void priorWindowHeightCannotChangeScaledHandoverPixelPitch() {
        class Target extends com.mojang.blaze3d.pipeline.RenderTarget {
            int allocations;
            Target() { super("Handover", null, null); }
            @Override public void resize(int w, int h) {
                width = w;
                height = h;
                allocations++;
            }
        }
        var target = new Target();
        StyleABackend.fitAtlas(target, new StyleAObjects.Crop(0, 0, 1280, 480, 1280, 480), 4096, false);
        var scaled = new StyleAObjects.Crop(0, 464, 1920, 616, 1280, 448);
        for (int i = 0; i < 60; ++i) {
            assertNull(StyleABackend.fitAtlas(target, scaled, 2048, true));
            assertEquals(scaled, StyleABackend.fitAtlas(target, scaled, 4096, true));
        }
        assertEquals(2, target.allocations);
        assertEquals(448, target.height);
    }

    @Test void nativeHandoverDropsOversizedGrowthPaddingOnceEvenAcrossPartialWindows() {
        class Target extends com.mojang.blaze3d.pipeline.RenderTarget {
            int allocations;
            Target() { super("Native handover", null, null); }
            @Override public void resize(int w, int h) {
                width = w;
                height = h;
                allocations++;
            }
        }
        for (int previous : new int[]{449, 480, 512, 513, 896}) {
            var target = new Target();
            var growth = new StyleAObjects.Crop(0, 0, 1440, previous, 1280, previous);
            assertSame(growth, StyleABackend.fitAtlas(target, growth, 4096, false));
            for (int frame = 0; frame < 120; frame++) {
                int height = 448 + (frame % 5) * 56;
                var crop = new StyleAObjects.Crop(0, 840 - height, 1440, height, 1280, 448);
                assertSame(crop, StyleABackend.fitAtlas(target, crop, 4096, true));
                assertEquals(448, target.height);
                assertEquals(2, target.allocations);
            }
        }
    }
}
