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
            // The first tick still quantizes to zero. At +24 only the growing mesh remains visible.
            assertEquals(tick <= 81 || tick >= 104 ? 2 : 4, draws.size());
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
        double previous = 0;
        // Skip frames before the midpoint and repeat the same timestamp while paused.
        for (double tick : new double[]{92, 92, 92.5, 93, 94, 95, 96, 97, 98, 99, 100, 101, 102, 103, 104, 130}) {
            var draws = frame(tick, false);
            var incoming = draws.stream().filter(d -> !d.complement()).findFirst().orElseThrow();
            double mix = incoming.alpha();
            if (tick == 92) assertEquals(.5, mix);
            else assertTrue(mix >= previous && mix - previous <= 5.0 / 64);
            previous = mix;
            if (tick >= 104) {
                assertEquals(1, mix);
                assertEquals(2, draws.size());
                assertTrue(incoming.model().m00() < 8);
            }
            for (var d : draws) assertEquals(mix, d.alpha());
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
        assertEquals(4, next.size());
        for (var d : next) {
            var prior = mid.stream().filter(p -> p.handle() == d.handle()).findFirst().orElseThrow();
            assertEquals(prior.model().m00(), d.model().m00());
            assertEquals(prior.alpha(), d.alpha());
        }
        assertTrue(frame(260, false).isEmpty());
        assertEquals(0, store.size());
    }
}