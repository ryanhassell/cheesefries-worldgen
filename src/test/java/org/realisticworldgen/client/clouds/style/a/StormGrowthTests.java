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

class StormGrowthTests {
    private final StyleAObjects<ByteBuffer> objects = new StyleAObjects<>();
    private final TileStore<ByteBuffer> store = new TileStore<>();
    private final TileStore.Gpu<ByteBuffer> gpu = new TileStore.Gpu<>() {
        public ByteBuffer create(String label, long bytes) {
            return ByteBuffer.allocate(Math.toIntExact(bytes)).order(ByteOrder.LITTLE_ENDIAN);
        }
        public void write(ByteBuffer buffer, byte[] data, int length) { buffer.put(0, data, 0, length); }
        public void close(ByteBuffer buffer) {}
    };

    private static StyleAPart part(int time, int size, int lod, boolean tower) {
        double x = time * .5;
        int y = tower ? 220 : 212;
        var faces = new PackedFace.Builder();
        for (int i = 0; i < size; i++) faces.add(i, 0, 0, TileTransform.DOWN, false, 0, 0x555555);
        var mesh = new PackedTile(0, PackedTile.Faces.of(faces.pack()), null, x - 4 * size, y, 316, 8, 8, 8);
        return new StyleAPart(tower ? StyleAPart.STORM : StyleAPart.STORM_FOOT, mesh, lod, size, null,
                x - 4 * size, y, 316, x + 4 * size, y + 8, 324, tower, !tower, x, 320, .5, 0, time);
    }

    private void upload(int time, int size, int lod) {
        var build = new StyleABuild(1, List.of(part(time, size, lod, true), part(time, size / 2, lod, false)), 0);
        objects.accept(build, store, gpu);
        assertEquals(2, store.drain(gpu, TileStore.BUDGET_LOW, time));
    }

    private List<StyleAObjects.Draw<ByteBuffer>> frame(double time, boolean shells) {
        var v = new StyleAObjects.View(time * .2, 142, 0, time, (long) time, null, null, null, 512, 512, 1, null);
        return objects.frame(v, store, gpu, shells ? new ArrayList<>() : null);
    }

    @Test void growingTowerAndFootShareAContinuousWidthAndKeepTheirMovingPivot() {
        objects.live(true);
        upload(0, 24, 1);
        frame(0, false);
        upload(80, 56, 1);
        double previous = 192;
        for (int tick = 80; tick <= 140; tick++) {
            var draws = frame(tick, false);
            assertEquals(2, draws.size());
            double xSpan = 0;
            for (var d : draws) {
                var m = d.model();
                double span = d.faces() * m.m00();
                assertEquals(tick * .3, m.m30() + span * .5, .001);
                assertEquals(320, m.m32() + m.m22() * .5, .001);
                assertEquals(8, m.m11());
                assertEquals(220 - 142, m.m31() + (d.kind() == StyleAPart.STORM ? 0 : 8));
                if (d.kind() == StyleAPart.STORM_FOOT) span *= 2;
                if (xSpan == 0) xSpan = span;
                else assertEquals(xSpan, span, .001);
            }
            double largest = draws.stream().mapToDouble(d -> d.faces() * d.model().m00()).max().orElseThrow();
            assertTrue(largest >= previous - .001 && largest <= previous + 5);
            previous = largest;
            if (tick == 92 || tick == 110) for (int p = 0; p < 256; p++) {
                double rank = (p + .5) / 256;
                assertEquals(2, draws.stream().filter(d -> StyleAObjects.cellPresent(d, rank)).count());
            }
        }
        assertEquals(448, previous);
        assertEquals(4, store.writes());
        assertEquals(2, store.size());
    }

    @Test void matchedStormTransfersCoverageOnceAndKeepsGrowingWithoutFrameHistory() {
        objects.live(true);
        upload(0, 24, 1);
        frame(0, false);
        upload(80, 56, 1);
        frame(80, false);
        // Skip frames before the midpoint and repeat the same timestamp while paused.
        for (double tick : new double[]{92, 92, 92.5, 93, 94, 95, 96, 97, 98, 99, 100, 101, 102, 103, 104, 130}) {
            var draws = frame(tick, false);
            assertEquals(2, draws.size());
            for (var d : draws) {
                assertEquals(1f, d.alpha());
                assertFalse(d.complement());
                assertEquals(192 + (tick - 80) * 256 / 60, 56 * d.model().m00(), .001);
            }
            for (int i = 0; i < 64; i++) {
                double rank = (i + .5) / 64;
                for (int kind : new int[]{StyleAPart.STORM, StyleAPart.STORM_FOOT}) {
                    assertEquals(1, draws.stream().filter(d -> d.kind() == kind && StyleAObjects.cellPresent(d, rank)).count());
                }
            }
        }
        assertEquals(4, store.writes());
    }

    @Test void lodChangesAndOtherShellsKeepNativeScale() {
        objects.live(true);
        upload(0, 24, 1);
        frame(0, false);
        upload(80, 56, 2);
        frame(80, false);
        for (var d : frame(90, false)) assertEquals(8, d.model().m00());
        frame(160, false);
        upload(240, 88, 2);
        frame(240, true);
        var shells = frame(270, true);
        assertEquals(4, shells.size());
        for (var d : shells) {
            assertEquals(8, d.model().m00());
            assertEquals(.5f, d.alpha());
        }
    }

    @Test void oldCapturesAndMinorWidthFluctuationsStayAtNativeSize() {
        objects.live(true);
        upload(0, 24, 1);
        frame(0, false);
        upload(80, 26, 1);
        frame(80, false);
        for (var d : frame(110, false)) {
            assertEquals(8, d.model().m00());
            assertEquals(.5f, d.alpha());
        }
        frame(140, false);
        upload(420, 60, 1);
        frame(420, false);
        for (var d : frame(450, false)) assertEquals(8, d.model().m00());
    }

    @Test void retreatDoesNotGrowAndRetirementFreezesAnInterruptedSwap() {
        objects.live(true);
        upload(0, 56, 1);
        frame(0, false);
        upload(80, 24, 1);
        frame(80, false);
        for (var d : frame(110, false)) {
            assertEquals(8, d.model().m00());
            assertEquals(.5f, d.alpha());
        }
        frame(140, false);
        upload(160, 56, 1);
        frame(160, false);
        var mid = frame(180, false);
        objects.expire(1, store, gpu);
        var next = frame(181, false);
        assertEquals(2, next.size());
        for (var d : next) {
            var prior = mid.stream().filter(p -> p.handle() == d.handle()).findFirst().orElseThrow();
            assertEquals(prior.model().m00(), d.model().m00());
            assertEquals(prior.upper(), prior.alpha());
            assertEquals(d.upper(), d.alpha());
            assertTrue(d.upper() < prior.upper());
        }
        assertTrue(frame(260, false).isEmpty());
        assertEquals(0, store.size());
    }

    private static StyleAPart shaped(int time, boolean tower) {
        boolean initial = time == 0;
        int sx = initial ? 24 : 56, sz = initial ? 12 : 20;
        int height = tower ? (initial ? 4 : 14) : (initial ? 1 : 3);
        if (time == 160) {
            sx = 72;
            sz = 30;
            height = tower ? 16 : 4;
        }
        double pivot = time * .5;
        double x = pivot - (initial ? 112 : 192), z = 320 - (initial ? 40 : 88);
        double y = (initial ? 220 : time == 160 ? 236 : 228) - (tower ? 0 : height * 8);
        var faces = new PackedFace.Builder();
        for (int i = 0; i < sx; i++) faces.add(i, 0, 0, TileTransform.DOWN, false, 0, 0x555555);
        faces.add(sx - 1, height - 1, sz - 1, TileTransform.NORTH, false, 0, 0x555555);
        var mesh = new PackedTile(0, PackedTile.Faces.of(faces.pack()), null, x, y, z, 8, 8, 8);
        return new StyleAPart(tower ? StyleAPart.STORM : StyleAPart.STORM_FOOT, mesh, 1, sx + 1, null,
                x, y, z, x + sx * 8, y + height * 8, z + sz * 8, tower, !tower, pivot, 320, .5, 0, time);
    }

    @Test void oneSurfaceInterpolatesBothAxesCrownAndShelfAcrossTheFullTransfer() {
        objects.live(true);
        for (int tick : new int[]{0, 80}) {
            objects.accept(new StyleABuild(1, List.of(shaped(tick, true), shaped(tick, false)), 0), store, gpu);
            if (tick == 80) {
                var pending = frame(80, false);
                assertEquals(2, pending.size());
                for (var d : pending) assertEquals(25, d.faces());
            }
            assertEquals(2, store.drain(gpu, TileStore.BUDGET_LOW, tick));
            frame(tick, false);
        }
        for (int i = 0; i <= 320; i++) {
            double tick = 80 + i * .25, t = i / 320., u = Math.min(1, i / 96.);
            double transfer = u * u * (3 - 2 * u);
            var draws = frame(tick, false);
            assertEquals(2, draws.size());
            for (var d : draws) {
                boolean tower = d.kind() == StyleAPart.STORM;
                assertEquals(1, d.alpha());
                assertFalse(d.complement());
                var m = d.model();
                int h = tower ? (i == 0 ? 4 : 14) : (i == 0 ? 1 : 3);
                assertEquals(192 + 256 * t, m.m00() * (i == 0 ? 24 : 56), .001);
                assertEquals(96 + 64 * t, m.m22() * (i == 0 ? 12 : 20), .001);
                assertEquals(tick * .3 - 112 - 80 * t, m.m30(), .001);
                assertEquals(280 - 48 * t, m.m32(), .001);
                assertEquals(78 + 8 * transfer, m.m31() + (tower ? 0 : h * m.m11()), .001);
                assertEquals(tower ? 32 + transfer * 80 : 8 + transfer * 16, h * m.m11(), .001);
            }
        }
        assertEquals(4, store.writes());
        assertEquals(2, store.size());
    }

    private void capture(int tick) {
        objects.accept(new StyleABuild(1, List.of(shaped(tick, true), shaped(tick, false)), 0), store, gpu);
    }

    private void growing(int promoted) {
        objects.live(true);
        for (int tick : new int[]{0, 80}) {
            capture(tick);
            assertEquals(2, store.drain(gpu, TileStore.BUDGET_LOW, tick));
            frame(tick == 0 ? 0 : promoted, false);
        }
    }

    // Both sides of the join, relative to their moving pivot.
    private double[] bounds(double tick) {
        var draws = frame(tick, false);
        assertEquals(2, draws.size());
        var tower = draws.stream().filter(d -> d.kind() == StyleAPart.STORM).findFirst().orElseThrow();
        var shelf = draws.stream().filter(d -> d.kind() == StyleAPart.STORM_FOOT).findFirst().orElseThrow();
        var m = tower.model();
        var s = shelf.model();
        boolean next = tower.faces() == 73;
        assertEquals(m.m30(), s.m30(), .001);
        assertEquals(m.m32(), s.m32(), .001);
        assertEquals(m.m31(), s.m31() + (next ? 4 : 3) * s.m11(), .001);
        return new double[]{m.m30() - tick * .3, m.m32(), (next ? 72 : 56) * m.m00(),
                (next ? 30 : 20) * m.m22(), m.m31(), (next ? 16 : 14) * m.m11(), s.m31()};
    }

    @Test void returnResumesBothAxesAfterOldBufferIsReleasedEvenOnRepeatedRetirement() {
        growing(80);
        var at = bounds(146);
        assertEquals(2, store.size());
        assertEquals(403.2, at[2], .001);
        for (int tick : new int[]{156, 161}) {
            objects.expire(1, store, gpu);
            assertArrayEquals(at, bounds(tick), .001);
            capture(80);
            assertArrayEquals(at, bounds(tick), .001);
        }
        assertEquals(448, bounds(175)[2], .001);
        assertEquals(4, store.writes());
    }

    @Test void latePromotionAndFollowingCaptureMeetAtTheStillVisibleEnvelope() {
        growing(91);
        bounds(158);
        capture(160);
        var prior = bounds(162);
        assertEquals(419.2, prior[2], .001);
        assertEquals(2, store.drain(gpu, TileStore.BUDGET_LOW, 162));
        assertArrayEquals(prior, bounds(162), .001);
        assertArrayEquals(prior, bounds(162.0001), .001);
        assertEquals(576, bounds(242)[2], .001);
        assertEquals(0, objects.droppedLive());
        assertEquals(2, store.size());
    }

    @Test void newerCaptureDuringRetirementKeepsTheFrozenJoinAndCrown() {
        growing(80);
        var prior = bounds(92);
        objects.expire(1, store, gpu);
        assertArrayEquals(prior, bounds(98), .001);
        capture(160);
        assertEquals(2, store.drain(gpu, TileStore.BUDGET_LOW, 98));
        assertArrayEquals(prior, bounds(98), .001);
        assertArrayEquals(prior, bounds(98.0001), .001);
        assertEquals(94, bounds(122)[4], .001);
        assertEquals(576, bounds(178)[2], .001);
        assertEquals(2, store.size());
    }

    @Test void duplicateCaptureCannotFinishTheLastTwentyTicksEarly() {
        growing(80);
        var prior = bounds(148);
        capture(80);
        store.drain(gpu, TileStore.BUDGET_LOW, 148);
        assertArrayEquals(prior, bounds(148), .001);
        assertEquals(409.6, prior[2], .001);
        assertEquals(448, bounds(160)[2], .001);
        assertEquals(4, store.writes());
    }

    private void measured(double at, int sx, int sz) {
        var parts = new ArrayList<StyleAPart>();
        for (boolean tower : new boolean[]{true, false}) {
            int y = tower ? 236 : 228;
            var faces = new PackedFace.Builder();
            for (int x = 0; x < sx; x++) for (int z = 0; z < sz; z++)
                faces.add(x, 0, z, TileTransform.DOWN, false, 0, 0x777777);
            var mesh = new PackedTile(0, PackedTile.Faces.of(faces.pack()), null, -24, y, 280, 24, 8, 24);
            parts.add(new StyleAPart(tower ? StyleAPart.STORM : StyleAPart.STORM_FOOT, mesh, 1, sx * sz, null,
                    -24, y, 280, -24 + sx * 24, y + 8, 280 + sz * 24, tower, !tower, 0, 320, .1, 0, at));
        }
        objects.accept(new StyleABuild(1, parts, 0), store, gpu);
        assertEquals(2, store.drain(gpu, TileStore.BUDGET_LOW, (long) at));
    }

    private List<StyleAObjects.Draw<ByteBuffer>> measuredFrame(double tick) {
        return objects.frame(new StyleAObjects.View(0, 142, 0, tick, (long) tick, null, null, null,
                512, 512, 1, null), store, gpu);
    }

    @Test void observedFractionalCapturesKeepTheirCadenceAndDoNotSkipTheNextHandoff() {
        objects.live(true);
        measured(528447.20, 7, 6); // 168 x 144
        measuredFrame(528447.20);
        measured(528527.02, 17, 14); // 408 x 336 after 79.82 source ticks
        measuredFrame(528547.02); // previous upload finished 20 game ticks late
        var prior = measuredFrame(528606.82);
        assertEquals(2, prior.size());
        for (var d : prior) {
            assertEquals(168 + 240 * 59.8 / 80, 17 * d.model().m00(), .001);
            assertEquals(144 + 192 * 59.8 / 80, 14 * d.model().m22(), .001);
        }
        measured(528606.84, 26, 21);
        assertEquals(0, objects.droppedLive());
        measuredFrame(528606.84);
        var next = measuredFrame(528606.8401);
        assertEquals(2, next.size());
        for (var d : next) {
            assertEquals(168 + 240 * 59.82 / 80, 26 * d.model().m00(), .001);
            assertEquals(144 + 192 * 59.82 / 80, 21 * d.model().m22(), .001);
        }
        assertEquals(24, measuredFrame(528687).getFirst().model().m00());
        assertEquals(2, store.size());
    }

    @Test void shortBirthCaptureStillUsesTheOriginalTransfer() {
        objects.live(true);
        measured(528447.20, 7, 6);
        measuredFrame(528447.20);
        measured(528487.02, 17, 14);
        measuredFrame(528487.02);
        assertEquals(288, measuredFrame(528517.02).getFirst().model().m00() * 17, .001);
        assertEquals(24, measuredFrame(528547.03).getFirst().model().m00());
    }

    @Test void fractionalCadenceKeepsLastFractionOfBothAxesOnTheNextCapture() {
        objects.live(true);
        measured(528447.20, 7, 6);
        measuredFrame(528447.20);
        measured(528527.02, 17, 14);
        measuredFrame(528527.02);
        measuredFrame(528606.83);
        assertEquals(2, store.size());
        measured(528606.84, 26, 21);
        measuredFrame(528606.84);
        var next = measuredFrame(528606.8401);
        assertEquals(2, next.size());
        for (var d : next) {
            assertEquals(407.46, 26 * d.model().m00(), .001);
            assertEquals(335.568, 21 * d.model().m22(), .001);
        }
        assertEquals(0, objects.droppedLive());
    }

    private List<StyleAObjects.Draw<ByteBuffer>> projected(double tick) {
        var p = new org.joml.Matrix4f().scaling(.002f, .005f, .001f);
        var view = new StyleAObjects.View(tick * .2, 142, 0, tick, (long) tick, null, null, null, 512, 512, 1, p);
        return objects.frame(view, store, gpu);
    }

    @Test void independentSurfacesShareTheEnvelopeWithoutAddingAnyRankFade() {
        objects.live(true);
        for (int tick : new int[]{0, 80}) {
            objects.accept(new StyleABuild(1, List.of(shaped(tick, true), shaped(tick, false)), 0), store, gpu);
            assertEquals(2, store.drain(gpu, TileStore.BUDGET_LOW, tick));
            projected(tick);
            assertNull(objects.blend());
        }
        for (int i = 1; i < 96; ++i) {
            var direct = projected(80 + i / 4.);
            var swap = objects.blend();
            assertNotNull(swap);
            assertEquals(i / 96., swap.fraction, 1e-6);
            assertEquals(2, direct.size());
            assertEquals(2, swap.after.size());
            assertEquals(2, swap.before.size());
            for (var following : swap.after) {
                var prior = swap.before.stream().filter(d -> d.kind() == following.kind()).findFirst().orElseThrow();
                assertTrue(direct.contains(following));
                assertEquals(1, following.alpha());
                assertEquals(1, prior.alpha());
                assertFalse(prior.complement());
                var a = prior.model();
                var b = following.model();
                assertEquals(a.m00() * 24, b.m00() * 56, .001);
                assertEquals(a.m22() * 12, b.m22() * 20, .001);
                assertEquals(a.m30(), b.m30(), .001);
                assertEquals(a.m31(), b.m31(), .001);
                assertEquals(a.m32(), b.m32(), .001);
                assertEquals(a.m11() * (prior.kind() == StyleAPart.STORM ? 4 : 1),
                        b.m11() * (prior.kind() == StyleAPart.STORM ? 14 : 3), .001);
            }
        }
        projected(104);
        assertNull(objects.blend());
        assertEquals(4, store.writes());
    }


    @Test void skyIsTransparentAndTheCaptureStaysBoundedAtWideResolutions() {
        assertEquals(1f, new org.joml.Vector4f().w);
        assertEquals(new org.joml.Vector4f(0, 0, 0, 0), StyleABackend.emptyGrowthPixel());
        var projection = new org.joml.Matrix4f().perspective(1.1f, 2560f / 1369, .1f, 3000f);
        var v = new StyleAObjects.View(0, 0, 0, 0, 0, null, null, null, 512, 512, 1, projection);
        var blend = new StyleAObjects.Blend<>(1, .5f);
        blend.include(v, new double[]{80, 20, -320, 130, 70, -260});
        var small = blend.crop(2560, 1369);
        assertEquals(small.width(), small.targetWidth());
        assertEquals(small.height(), small.targetHeight());
        assertTrue(small.x() > 0 && small.y() > 0);
        assertTrue(small.restore(2560, 1369).mul(small.capture(2560, 1369, projection)).equals(projection, .00001f));
        assertEquals(1_146_880, small.targetWidth() * small.targetHeight());
        blend.include(v, new double[]{-10, -1, -1, 30, 40, 1});
        for (int[] pixels : new int[][]{{1, 1}, {1440, 840}, {2560, 1369}, {3840, 2160}}) {
            int w = pixels[0], h = pixels[1];
            var full = blend.crop(w, h);
            assertEquals(0, full.x());
            assertEquals(0, full.y());
            assertEquals(w, full.width());
            assertEquals(h, full.height());
            assertTrue(full.targetWidth() * full.targetHeight() <= 1_146_880);
            assertTrue(full.restore(w, h).mul(full.capture(w, h, projection)).equals(projection, .00001f));
        }
    }


    @Test void resizingReusesBothHalvesWithoutRescalingVisiblePixels() {
        class Target extends com.mojang.blaze3d.pipeline.RenderTarget {
            int allocations;
            Target() { super("Storm test", null, null); }
            @Override public void resize(int w, int h) {
                width = w;
                height = h;
                allocations++;
            }
        }
        var target = new Target();
        var vp = new org.joml.Matrix4f().perspective(1.1f, 1.7f, .1f, 3000f);
        for (int frame = 0; frame < 192; frame++) {
            int h = 800 + (frame < 96 ? frame : 191 - frame);
            var original = new StyleAObjects.Crop(126, 0, 1600, h, 1280, h);
            var crop = StyleABackend.fitAtlas(target, original, 4096, false);
            assertEquals(2560, target.width);
            assertEquals(crop.targetHeight(), target.height);
            assertTrue(target.height >= h && target.height <= Math.min(896, h + 64));
            assertEquals(crop.targetHeight(), crop.height());
            assertEquals(original.x(), crop.x());
            assertEquals(original.width(), crop.width());
            assertTrue(crop.restore(1920, h).mul(crop.capture(1920, h, vp)).equals(vp, .00001f));
        }
        assertTrue(target.allocations <= 5);
        var wide = new StyleAObjects.Crop(0, 0, 2560, 1369, 1280, 896);
        assertNull(StyleABackend.fitAtlas(target, wide, 2048, false));
        var narrow = new StyleAObjects.Crop(0, 0, 1024, 840, 1024, 840);
        assertNotNull(StyleABackend.fitAtlas(target, narrow, 2048, false));
        assertEquals(2048, target.width);
        int allocations = target.allocations;
        for (int i = 0; i < 96; i++) {
            assertNull(StyleABackend.fitAtlas(target, wide, 2048, false));
            assertNotNull(StyleABackend.fitAtlas(target, narrow, 2048, false));
        }
        assertEquals(allocations, target.allocations);
    }
}
