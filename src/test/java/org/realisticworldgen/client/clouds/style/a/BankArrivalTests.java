package org.realisticworldgen.client.clouds.style.a;

import java.nio.ByteBuffer;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudSmoothing;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.PackedFace;
import org.realisticworldgen.client.clouds.SkyTileGrid;
import org.realisticworldgen.client.clouds.gpu.PackedTile;
import org.realisticworldgen.client.clouds.gpu.TileStore;
import org.realisticworldgen.client.clouds.gpu.TileTransform;

import static org.junit.jupiter.api.Assertions.*;

class BankArrivalTests {
    private final SkyTileGrid.TileKey key = new SkyTileGrid.TileKey(CloudSource.GROUP_MID, 0, 0);
    private final long id = SkyTileGrid.id(key);
    private final StyleAObjects<ByteBuffer> objects = new StyleAObjects<>();
    private final TileStore<ByteBuffer> store = new TileStore<>();
    private final TileStore.Gpu<ByteBuffer> gpu = new TileStore.Gpu<>() {
        public ByteBuffer create(String name, long n) { return ByteBuffer.allocate(Math.toIntExact(n)); }
        public void write(ByteBuffer b, byte[] bytes, int n) { b.put(0, bytes, 0, n); }
        public void close(ByteBuffer b) {}
    };

    private double frame(int t) {
        var view = new StyleAObjects.View(6, 100, 6, t, t, null, null, null, 512, 512, 1, null);
        var draws = objects.frame(view, store, gpu);
        if (draws.isEmpty()) return 0;
        assertEquals(1, draws.size());
        int kept = 0;
        for (int k = 0; k < 64; k++) {
            if (StyleAObjects.cellPresent(draws.getFirst(), (k + .5) / 64)) kept++;
        }
        return kept / 64.0;
    }

    private void upload() {
        var b = new PackedFace.Builder();
        b.add(0, 0, 0, TileTransform.DOWN, false, 0, 0x555555);
        var mesh = new PackedTile(0, PackedTile.Faces.of(b.pack()), PackedTile.Faces.of(new PackedFace.Builder().pack()),
                0, 152, 0, 12, 4, 12);
        var part = new StyleAPart(StyleAPart.DECK, mesh, 0, 1, key, 0, 152, 0, 12, 156, 12, false, false, 0, 0, 0, 0, 0);
        objects.accept(new StyleABuild(id, List.of(part), 0), store, gpu);
        store.drain(gpu, TileStore.BUDGET_LOW, 0);
    }

    @Test void rainFormingInAnEmptyTileUsesTheNormalFade() {
        objects.live(true);
        frame(0);
        objects.accept(new StyleABuild(id, List.of(), 0), store, gpu);
        upload();
        assertEquals(0, frame(1));
        double last = 0;
        for (int t = 1; t <= CloudSmoothing.FADE_IN_TICKS; t++) {
            double now = frame(t + 1);
            assertTrue(now >= last && now - last <= 2.0 / 64);
            last = now;
        }
        assertEquals(1, last);
    }

    @Test void firstSightAndExpiredTilesStillAppearImmediately() {
        objects.live(true);
        frame(0);
        objects.accept(new StyleABuild(id, List.of(), 0), store, gpu);
        objects.expire(id, store, gpu);
        upload();
        assertEquals(1, frame(1));
    }
}
