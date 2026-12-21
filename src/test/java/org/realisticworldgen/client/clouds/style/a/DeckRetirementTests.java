package org.realisticworldgen.client.clouds.style.a;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudSmoothing;
import org.realisticworldgen.client.clouds.PackedFace;
import org.realisticworldgen.client.clouds.SkyTileGrid;
import org.realisticworldgen.client.clouds.gpu.PackedTile;
import org.realisticworldgen.client.clouds.gpu.TileStore;
import org.realisticworldgen.client.clouds.gpu.TileTransform;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DeckRetirementTests {
    private final StyleAObjects<ByteBuffer> objects = new StyleAObjects<>();
    private final TileStore<ByteBuffer> store = new TileStore<>();
    private final TileStore.Gpu<ByteBuffer> gpu = new TileStore.Gpu<>() {
        public ByteBuffer create(String label, long capacity) {
            return ByteBuffer.allocate(Math.toIntExact(capacity)).order(ByteOrder.LITTLE_ENDIAN);
        }
        public void write(ByteBuffer buffer, byte[] data, int length) { buffer.put(0, data, 0, length); }
        public void close(ByteBuffer buffer) {}
    };

    private static PackedTile.Faces pair(int x, boolean rim) {
        var faces = new PackedFace.Builder();
        for (int i = x; i <= x + 1; i++) faces.add(i, 0, 0, TileTransform.DOWN, rim, 0, 0x555555);
        return PackedTile.Faces.of(faces.pack());
    }

    private void build(int x, int lod) {
        var tile = new PackedTile(0, pair(x, false), pair(x + 4, true), 0, 152, 0, 4, 4, 4);
        var part = new StyleAPart(StyleAPart.DECK, tile, lod, 4, new SkyTileGrid.TileKey(0, 0, 0),
                0, 152, 0, 28, 156, 4, false, false, 0, 0, 0, 0, 0);
        objects.accept(new StyleABuild(1, List.of(part), 0), store, gpu);
    }

    // One bit for each of the shader's 64 dither intervals on each downward face.
    private long[] frame(int tick) {
        var view = new StyleAObjects.View(6, 90, 2, tick, tick, null, null, null, 512, 512, 1, null);
        var draws = new ArrayList<StyleAObjects.Draw<ByteBuffer>>();
        var bodies = objects.frame(view, store, gpu, draws);
        draws.addAll(bodies);
        long[] result = new long[7];
        for (var draw : draws) {
            long mask = 0;
            for (int i = 0; i < 64; i++) {
                if (StyleAObjects.cellPresent(draw, (i + .5) / 64)) mask |= 1L << i;
            }
            int[] runs = draw.runs();
            for (int i = 0; i < runs.length; i += 2) {
                for (int k = runs[i]; k < runs[i] + runs[i + 1]; k++) {
                    int x = PackedFace.x(draw.buffer().getInt(k * PackedFace.BYTES));
                    assertEquals(0, result[x] & mask, "overdraw at x=" + x);
                    result[x] |= mask;
                }
            }
        }
        return result;
    }

    private void start() {
        objects.live(true);
        build(0, 1);
        store.drain(gpu, TileStore.BUDGET_LOW, 0);
        frame(0);
        assertEquals(-1L, frame(80)[0]);
    }

    private void swap(int lod) {
        start();
        build(1, lod);
        store.drain(gpu, TileStore.BUDGET_LOW, 80);
        frame(80);
    }

    private void clears(int tick, boolean empty) {
        long[] before = frame(tick);
        assertEquals(-1L, before[1]);
        if (empty) objects.accept(new StyleABuild(1, List.of(), 0), store, gpu);
        else objects.expire(1, store, gpu);
        for (int t = 0; t <= CloudSmoothing.FADE_OUT_TICKS; t++) {
            long[] expected = before.clone();
            double level = CloudSmoothing.snap(1 - t / CloudSmoothing.FADE_OUT_TICKS);
            for (int i = (int) (64 * level); i < 64; i++) {
                for (int x = 0; x < expected.length; x++) expected[x] &= ~(1L << i);
            }
            assertArrayEquals(expected, frame(tick + t), "fade tick " + t);
        }
        assertEquals(0, store.pending());
        assertEquals(0, store.size());
    }

    @Test void emptyDeckCannotReviveRemovedFaces() {
        swap(1);
        assertEquals(1, objects.handOvers());
        assertEquals(0, frame(160)[0]);
        clears(160, true);
    }

    @Test void expiredTileKeepsItsPartialHandOver() {
        swap(1);
        clears(110, false);
    }

    @Test void interruptedDetailSwapKeepsBothHalves() {
        swap(2);
        assertEquals(1, objects.crossFades());
        clears(100, true);
    }

    @Test void queuedReplacementDoesNotEraseVisibleDeck() {
        start();
        build(1, 1);
        assertEquals(1, store.pending());
        clears(80, false);
    }

    @Test void returningDuringClearDoesNotFlashOldFacesOrResetStrength() {
        swap(1);
        frame(160);
        objects.expire(1, store, gpu);
        long[] halfway = frame(190);
        assertEquals(32, Long.bitCount(halfway[1]));
        assertEquals(0, halfway[0]);
        build(1, 1);
        assertArrayEquals(halfway, frame(190));
        store.drain(gpu, TileStore.BUDGET_LOW, 190);
        assertArrayEquals(halfway, frame(190));
        assertEquals(48, Long.bitCount(frame(205)[2]));
        objects.expire(1, store, gpu);
        assertEquals(48, Long.bitCount(frame(205)[2]));
        assertEquals(0, Long.bitCount(frame(250)[2]));
        assertEquals(0, store.size());
    }

    @Test void interruptedLodExchangeResumesWithoutRedrawingClearedPixels() {
        swap(2);
        frame(100);
        objects.expire(1, store, gpu);
        long[] halfway = frame(115);
        build(1, 2);
        assertArrayEquals(halfway, frame(115));
        store.drain(gpu, TileStore.BUDGET_LOW, 115);
        assertArrayEquals(halfway, frame(115));
        assertEquals(-1L, frame(175)[1]);
        assertEquals(0, frame(175)[0]);
        assertEquals(1, store.size());
    }

    @Test void liveDeckAppearsInFullOnFirstUploadEvenAfterQueueDelay() {
        objects.live(true);
        build(0, 1);
        assertEquals(0, frame(0)[0]);
        assertEquals(0, frame(15)[0]);
        assertEquals(1, store.drain(gpu, TileStore.BUDGET_LOW, 16));
        for (int tick = 16; tick <= 90; tick++) {
            long[] pixels = frame(tick);
            assertEquals(-1L, pixels[0], "body at " + tick);
            assertEquals(-1L, pixels[4], "rim at " + tick);
            if (tick == 17) build(0, 1);
        }
        assertEquals(0, objects.droppedLive());
        assertEquals(1, store.size());
    }

    @Test void plainTileStillFadesFromItsEntranceLevel() {
        build(0, 1);
        store.drain(gpu, TileStore.BUDGET_LOW, 0);
        frame(0);
        assertEquals(32, Long.bitCount(frame(30)[0]));
        objects.expire(1, store, gpu);
        assertEquals(32, Long.bitCount(frame(30)[0]));
        assertEquals(16, Long.bitCount(frame(45)[0]));
        assertEquals(0, Long.bitCount(frame(60)[0]));
        assertEquals(0, store.size());
    }
}
