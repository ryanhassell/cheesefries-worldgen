package org.realisticworldgen.client.clouds.style.a;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudDistanceFade;
import org.realisticworldgen.client.clouds.PackedFace;
import org.realisticworldgen.client.clouds.gpu.PackedTile;
import org.realisticworldgen.client.clouds.gpu.TileStore;
import org.realisticworldgen.client.clouds.gpu.TileTransform;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StormAltitudeTests {
    private final StyleAObjects<ByteBuffer> objects = new StyleAObjects<>();
    private final TileStore<ByteBuffer> store = new TileStore<>();
    private final TileStore.Gpu<ByteBuffer> gpu = new TileStore.Gpu<>() {
        public ByteBuffer create(String label, long capacity) {
            return ByteBuffer.allocate(Math.toIntExact(capacity)).order(ByteOrder.LITTLE_ENDIAN);
        }
        public void write(ByteBuffer buffer, byte[] data, int length) { buffer.put(0, data, 0, length); }
        public void close(ByteBuffer buffer) {}
    };


    private final Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(70), 16f / 9, .05f, 4096);
    private int tick;

    private void upload(int kind) {
        upload(kind, false);
    }

    private void upload(int kind, boolean puffy) {
        // The distant end always intersects the frustum, but only the nearer
        // cell at z = -256 .. -240 can contribute at eight chunks.
        var body = new PackedFace.Builder();
        var rim = new PackedFace.Builder();
        for (int z : new int[]{0, 64}) {
            body.add(0, 0, z, TileTransform.DOWN, false, 0, 0x555555);
            body.add(0, 0, z, TileTransform.UP, false, 0, 0x555555);
            if (puffy) rim.add(1, 0, z, TileTransform.DOWN, true, 0, 0x555555);
        }
        var tile = new PackedTile(0, PackedTile.Faces.of(body.pack()), puffy ? PackedTile.Faces.of(rim.pack()) : null,
                -8, 320, -1280, 16, 16, 16);
        var part = new StyleAPart(kind, tile, 1, puffy ? 6 : 4, null, -8, 320, -1280, puffy ? 24 : 8, 336, -240,
                kind == StyleAPart.STORM, kind == StyleAPart.STORM_FOOT, 0, -500, 0, 0, 0);
        objects.live(true);
        objects.accept(new StyleABuild(1, List.of(part), 0), store, gpu);
        assertEquals(1, store.drain(gpu, TileStore.BUDGET_LOW, 0));
    }

    private int faces(double y, Matrix4f vp) {
        tick++;
        var view = new StyleAObjects.View(0, y, 0, tick, tick, null, null, null, 4096, 4096, 1, vp);
        return objects.frame(view, store, gpu).stream().mapToInt(StyleAObjects.Draw::faces).sum();
    }

    private void puffy(double y, Matrix4f vp, int expected) {
        var rims = new ArrayList<StyleAObjects.Draw<ByteBuffer>>();
        tick++;
        var view = new StyleAObjects.View(0, y, 0, tick, tick, null, null, null, 4096, 4096, 1, vp);
        var bodies = objects.frame(view, store, gpu, rims);
        assertEquals(expected, bodies.stream().mapToInt(StyleAObjects.Draw::faces).sum(), "body");
        assertEquals(expected, rims.stream().mapToInt(StyleAObjects.Draw::faces).sum(), "rim");
    }

    @Test void puffyBodyAndShellReturnTogetherWithoutAnotherUpload() {
        double saved = CloudDistanceFade.fadeEnd();
        try {
            upload(StyleAPart.STORM, true);
            long bytes = objects.heldBytes(store);
            CloudDistanceFade.set(CloudDistanceFade.cloudEnd(16));
            puffy(64, projection, 0);
            puffy(64, new Matrix4f(projection).rotateX(-.8f), 2);
            puffy(64, new Matrix4f(projection).m31(.1f), 2);
            puffy(64, null, 2);
            puffy(139, projection, 2); // grazing cell diagonal
            CloudDistanceFade.set(CloudDistanceFade.cloudEnd(32));
            puffy(64, projection, 2);
            CloudDistanceFade.set(CloudDistanceFade.cloudEnd(2));
            puffy(64, projection, 0);
            assertEquals(bytes, objects.heldBytes(store));
        } finally {
            CloudDistanceFade.set(saved);
        }
    }

    @Test void climbAndDescentKeepTheSameUploadedAnvilAtBothGrazingEdges() {
        double saved = CloudDistanceFade.fadeEnd();
        try {
            CloudDistanceFade.setRenderDistance(8);
            upload(StyleAPart.STORM);
            for (int pass = 0; pass < 2; pass++) {
                assertEquals(0, faces(64, projection));
                assertEquals(2, faces(139, projection)); // keep the cell diagonal guard
                assertEquals(2, faces(156, projection));
                assertEquals(4, faces(328, projection));
                assertEquals(2, faces(500, projection));
                assertEquals(2, faces(517, projection));
                assertEquals(0, faces(600, projection));
                assertEquals(2, faces(500, projection));
                assertEquals(4, faces(328, projection));
                assertEquals(2, faces(156, projection));
            }
            assertEquals(1, objects.size());
        } finally {
            CloudDistanceFade.set(saved);
        }
    }

    @Test void distantFootKeepsTheUnboundedAndCustomProjectionPaths() {
        double saved = CloudDistanceFade.fadeEnd();
        try {
            CloudDistanceFade.setRenderDistance(8);
            upload(StyleAPart.STORM_FOOT);
            assertEquals(2, faces(64, null));
            assertEquals(2, faces(64, new Matrix4f(projection).m31(.1f)));
            assertEquals(2, faces(64, new Matrix4f(projection).rotateX(-.8f)));
            assertEquals(0, faces(64, projection));
            CloudDistanceFade.setRenderDistance(16);
            assertEquals(2, faces(64, projection));
            CloudDistanceFade.set(0);
            assertEquals(2, faces(64, projection));
        } finally {
            CloudDistanceFade.set(saved);
        }
    }
}
