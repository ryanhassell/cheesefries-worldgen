package org.realisticworldgen.client.clouds.style.a;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.PackedFace;
import org.realisticworldgen.client.clouds.gpu.PackedTile;
import org.realisticworldgen.client.clouds.gpu.TileStore;
import org.realisticworldgen.client.clouds.gpu.TileTransform;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StormLodTests {
    private final StyleAObjects<ByteBuffer> objects = new StyleAObjects<>();
    private final TileStore<ByteBuffer> store = new TileStore<>();
    private final TileStore.Gpu<ByteBuffer> gpu = new TileStore.Gpu<>() {
        public ByteBuffer create(String label, long bytes) {
            return ByteBuffer.allocate(Math.toIntExact(bytes)).order(ByteOrder.LITTLE_ENDIAN);
        }
        public void write(ByteBuffer buffer, byte[] data, int length) { buffer.put(0, data, 0, length); }
        public void close(ByteBuffer buffer) {}
    };

    // Packed-grid strips at the two real storm levels. Both pieces drift about the same pivot.
    private static StyleAPart strip(int tick, int level, int width, boolean tower) {
        int cell = 12 << level, count = width / cell;
        double x = tick * .5, y = tower ? 220 : 212;
        var faces = new PackedFace.Builder();
        for (int i = 0; i < count; i++) faces.add(i, 0, 0, TileTransform.DOWN, false, 0, 0x555555);
        var mesh = new PackedTile(0, PackedTile.Faces.of(faces.pack()), null,
                x - width / 2., y, 320, cell, 8, cell);
        return new StyleAPart(tower ? StyleAPart.STORM : StyleAPart.STORM_FOOT, mesh, level, count, null,
                x - width / 2., y, 320, x + width / 2., y + 8, 320 + cell,
                tower, !tower, x, 320, .5, 0, tick);
    }

    private void upload(int tick, int level, int width) {
        objects.accept(new StyleABuild(1, List.of(strip(tick, level, width, true),
                strip(tick, level, width, false)), 0), store, gpu);
        assertEquals(2, store.drain(gpu, TileStore.BUDGET_LOW, tick));
    }

    private List<StyleAObjects.Draw<ByteBuffer>> frame(int t) {
        return objects.frame(new StyleAObjects.View(0, 142, 0, t, t, null, null, null,
                512, 512, 1, null), store, gpu);
    }

    @Test void growthThroughARealGridChangeStaysCompactInBothDirections() {
        objects.live(true);
        upload(45, 2, 192);
        frame(45);
        upload(125, 1, 432);
        checkGrowth(125, 192, 432);
        upload(205, 2, 768);
        checkGrowth(205, 432, 768);
        assertEquals(6, store.writes());
        assertEquals(2, store.size());
    }

    private void checkGrowth(int start, int from, int to) {
        for (int elapsed : new int[]{0, 8, 8, 16, 30, 40}) {
            var draws = frame(start + elapsed);
            assertEquals(elapsed == 8 ? 4 : 2, draws.size());
            for (var d : draws) {
                double width = d.faces() * d.model().m00();
                assertEquals(from + (to - from) * elapsed / 40., width, .001);
                assertEquals((start + elapsed) * .5, d.model().m30() + width / 2, .001);
                assertEquals(8, d.model().m11());
                assertEquals(elapsed == 8 ? .5 : 1, StyleAObjects.presence(d));
            }
        }
    }

    @Test void twoCoarseCellsOfEdgeRoundingAreNotEvidenceOfGrowth() {
        objects.live(true);
        upload(45, 1, 192);
        frame(45);
        upload(125, 2, 288);
        frame(125);
        var draws = frame(145);
        assertEquals(4, draws.size());
        for (var d : draws) {
            assertEquals(.5, d.alpha());
            assertEquals(d.complement() ? 24 : 48, d.model().m00());
        }
    }
}