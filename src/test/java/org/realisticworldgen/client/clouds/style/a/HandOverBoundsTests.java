package org.realisticworldgen.client.clouds.style.a;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudDistanceFade;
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

class HandOverBoundsTests {
    private final StyleAObjects<ByteBuffer> objects = new StyleAObjects<>();
    private final TileStore<ByteBuffer> store = new TileStore<>();
    private final TileStore.Gpu<ByteBuffer> gpu = new TileStore.Gpu<>() {
        public ByteBuffer create(String label, long capacity) {
            return ByteBuffer.allocate(Math.toIntExact(capacity)).order(ByteOrder.LITTLE_ENDIAN);
        }
        public void write(ByteBuffer buffer, byte[] data, int length) { buffer.put(0, data, 0, length); }
        public void close(ByteBuffer buffer) {}
    };

    private void build(int x, int direction) {
        build(x, direction, 0);
    }

    private void build(int x, int direction, double origin) {
        var body = new PackedFace.Builder();
        var rim = new PackedFace.Builder();
        body.add(x, 0, 0, direction, false, 0, 0x555555);
        rim.add(x, 0, 1, direction, true, 0, 0x555555);
        var tile = new PackedTile(0, PackedTile.Faces.of(body.pack()), PackedTile.Faces.of(rim.pack()),
                origin, 152, 0, 4, 4, 4);
        var part = new StyleAPart(StyleAPart.DECK, tile, 1, 2, new SkyTileGrid.TileKey(0, 0, 0),
                origin + x * 4, 152, 0, origin + x * 4 + 4, 156, 8, false, false, 0, 0, 0, 0, 0);
        objects.accept(new StyleABuild(1, List.of(part), 0), store, gpu);
    }

    private List<StyleAObjects.Draw<ByteBuffer>> frame(int tick, double x, Matrix4f planes) {
        var view = new StyleAObjects.View(x, 90, 2, tick, tick, null, null, null, 512, 512, 1, planes);
        var draws = new ArrayList<StyleAObjects.Draw<ByteBuffer>>();
        draws.addAll(objects.frame(view, store, gpu, draws));
        return draws;
    }

    private void swap(int old, int next, int direction) {
        objects.live(true);
        build(old, direction);
        store.drain(gpu, TileStore.BUDGET_LOW, 0);
        assertEquals(2, frame(0, 42, null).size());
        build(next, direction);
        assertEquals(1, objects.handOvers());
        assertEquals(2, frame(1, 42, null).size()); // old upload still visible
        store.drain(gpu, TileStore.BUDGET_LOW, 1);
        frame(1, 42, null);
    }

    @Test void bothShellAndBodyKeepTheirVisibleSideDuringTheSwap() {
        swap(0, 20, TileTransform.EAST);
        for (int step = 0; step < 60; step++) {
            var draws = frame(1 + step, 10 + step, null).stream()
                    .filter(StyleAObjects.Draw::complement).toList();
            assertEquals(2, draws.size(), "outgoing faces at " + step);
            for (var d : draws) {
                assertEquals(1, d.faces());
                assertEquals(CloudSmoothing.snap(step / CloudSmoothing.FADE_IN_TICKS), d.alpha());
            }
        }
        assertTrue(frame(61, 69, null).isEmpty()); // only the far-facing replacement remains
    }

    private void assertOutgoing(int tick, int step) {
        var outgoing = frame(tick, 42, null).stream().filter(StyleAObjects.Draw::complement).toList();
        assertEquals(2, outgoing.size());
        for (var d : outgoing) assertEquals(CloudSmoothing.snap(step / CloudSmoothing.FADE_IN_TICKS), d.alpha());
    }

    @Test void consecutiveDeckChangesKeepBothFullFadesAtTheWorkerCadence() {
        swap(0, 20, TileTransform.DOWN);
        frame(59, 42, null);
        build(21, TileTransform.DOWN);
        assertEquals(0, objects.droppedLive());
        assertEquals(2, objects.handOvers());
        store.drain(gpu, TileStore.BUDGET_LOW, 60);
        // The next buffer is ready before the first sixty-tick handover ends.
        assertOutgoing(60, 59);
        assertEquals(2, frame(61, 42, null).size());
        assertOutgoing(62, 1);
        assertOutgoing(120, 59);
        assertEquals(2, frame(121, 42, null).size());
        assertEquals(1, store.entries().size());
    }

    @Test void retirementCancelsAReadySuccessorDuringThePreviousFade() {
        swap(0, 20, TileTransform.DOWN);
        frame(59, 42, null);
        build(21, TileTransform.DOWN);
        store.drain(gpu, TileStore.BUDGET_LOW, 60);
        frame(60, 42, null);
        objects.expire(1, store, gpu);
        assertEquals(0, store.pending());
        assertEquals(1, store.entries().size());
        assertTrue(frame(120, 42, null).isEmpty());
        assertTrue(store.entries().isEmpty());
    }

    @Test void onlyTheOutgoingDeckIsInsideTheCamera() {
        swap(0, 20, TileTransform.DOWN);
        var m = new Matrix4f().setPerspective((float) Math.toRadians(60), 1, .1f, 1024)
                .rotateX((float) (-Math.PI / 2));
        assertEquals(2, frame(1, 2, m).size());
        assertTrue(frame(31, 42, new Matrix4f().setOrtho(-16, 16, -8, 8, -128, 128)).isEmpty());
        assertTrue(frame(61, 2, m).isEmpty());
        assertEquals(2, frame(62, 82, m).size());
        build(21, TileTransform.DOWN);
        store.drain(gpu, TileStore.BUDGET_LOW, 63);
        assertTrue(frame(63, 2, m).isEmpty(), "a second swap must not inherit the first ghost box");
    }

    @Test void outgoingFacesRetainTheirDistanceFadePipeline() {
        double previous = CloudDistanceFade.fadeEnd();
        try {
            CloudDistanceFade.set(128);
            swap(27, 0, TileTransform.DOWN);
            var draws = frame(1, 0, null);
            assertEquals(2, draws.size());
            assertTrue(draws.stream().allMatch(StyleAObjects.Draw::band));
            assertTrue(frame(61, 0, null).stream().noneMatch(StyleAObjects.Draw::band));
        } finally {
            CloudDistanceFade.set(previous);
        }
    }

    @Test void replacementBeyondRangeCannotCullNearbyOutgoingFaces() {
        double previous = CloudDistanceFade.fadeEnd();
        try {
            CloudDistanceFade.set(128);
            swap(0, 41, TileTransform.DOWN);
            assertEquals(2, frame(1, 0, null).size());
            assertTrue(frame(61, 0, null).isEmpty());
        } finally {
            CloudDistanceFade.set(previous);
        }
    }

    @Test void fractionalOriginsUseTheRepackedCellPosition() {
        double previous = CloudDistanceFade.fadeEnd();
        try {
            CloudDistanceFade.set(148); // band starts at 111
            objects.live(true);
            build(27, TileTransform.DOWN, -1.5);
            store.drain(gpu, TileStore.BUDGET_LOW, 0);
            assertTrue(frame(0, 0, null).stream().noneMatch(StyleAObjects.Draw::band));
            build(0, TileTransform.DOWN, 1.5);
            store.drain(gpu, TileStore.BUDGET_LOW, 1);
            // Both origins round to cell zero. The old outer edge is now 113.5 instead of 110.5.
            var draws = frame(1, 0, null);
            assertEquals(2, draws.size());
            assertTrue(draws.stream().allMatch(StyleAObjects.Draw::band));
        } finally {
            CloudDistanceFade.set(previous);
        }
    }
}
