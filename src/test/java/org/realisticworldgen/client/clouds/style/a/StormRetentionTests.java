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
}
