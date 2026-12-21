package org.realisticworldgen.client.clouds.style.c;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.LayerStack;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.client.clouds.style.c.SoftFieldPack.*;

class SoftDeckShapeTests {
    private static final class Sky implements CloudSource {
        boolean live = true, nimbo;
        int reads;
        float rain, cover = .5f;
        byte kind = LayerStack.STRATOCUMULUS;
        public long sourceId() { return 9287; }
        public boolean live() { return live; }
        public double tick() { return 80; }
        public boolean ready() { return true; }
        public void steeringWind(double x, double z, int g, double[] v) {}
        public void cells(double x, double z, double radius, List<CloudCell> out) {
            out.add(new CloudCell(7, CloudCell.KIND_THUNDER, 1, 300, 0, 55, 0, 1200, .5, 20, .01, 1,
                    400, 800, 790, 650, 790, 1800, 1, 0));
        }
        public float rainIntensity(double x, double z) { reads++; return rain; }
        public void layers(double x, double z, double ground, LayerStack s) {
            s.clear(ground);
            s.lowType = kind;
            s.lowCover = s.midCover = cover;
            s.lowBaseY = 200;
            s.lowTopY = 240;
            s.midBaseY = nimbo ? 200 : 320;
            s.midTopY = 360;
            s.nimbostratus = nimbo;
        }
    }

    @Test void dryDecksBreakUpAtDifferentScalesWithStableBases() {
        Sky sky = new Sky();
        var cap = StyleCScene.capture(sky, 0, 0, 63, 0, 0);
        assertTrue(sky.reads < 4600);
        int[] edges = new int[2];
        for (int h = 0; h < 2; h++) {
            int air = 0;
            float peak = 0;
            for (int z = 0; z < 256; z++) {
                boolean clear = false;
                for (int x = 0; x < 256; x++) {
                    float base = layerValue(cap.layers, h, x, z, 0);
                    float top = layerValue(cap.layers, h, x, z, 1);
                    assertEquals(h == 0 ? 200 : 320, base);
                    assertTrue(top > base && top <= (h == 0 ? 272 : 360));
                    peak = Math.max(peak, top);
                    boolean gap = layerValue(cap.layers, h, x, z, 2) == 0;
                    if (gap) air++;
                    if (x > 0 && gap != clear) edges[h]++;
                    clear = gap;
                }
            }
            assertTrue(air > 5000 && air < 33000);
            assertTrue(peak > (h == 0 ? 260 : 350));
        }
        assertTrue(edges[1] > 1.3 * edges[0]);
    }

    @Test void recenterAcrossNegativeCoordinatesAndDriftKeepsSameProfiles() {
        Sky sky = new Sky();
        var a = StyleCScene.capture(sky, -65536, 0, 63, 0, 0);
        var b = StyleCScene.capture(sky, -65536 + 64 + 3.5, -64 - 5, 63, 3.5, -5);
        for (int z = 0; z < 255; z += 5)
            for (int x = 1; x < 256; x += 5)
                for (int h = 0; h < 2; h++)
                    for (int k = 0; k < 4; k++)
                        assertEquals(layerValue(a.layers, h, x, z, k), layerValue(b.layers, h, x - 1, z + 1, k));
        assertArrayEquals(a.low, b.low);
    }

    @Test void protectedColumnsAndStormRecordsMatchOriginalPages() {
        Sky sky = new Sky();
        sky.rain = .01f;
        unchanged(sky);
        sky.rain = 0;
        sky.nimbo = true;
        unchanged(sky);
        sky.nimbo = false;
        sky.cover = 0;
        unchanged(sky);
        sky.cover = 1;
        unchanged(sky);
        sky.cover = .45f;
        sky.kind = LayerStack.FOG;
        unchanged(sky);
    }

    private static void unchanged(Sky sky) {
        sky.live = false;
        var ref = StyleCScene.capture(sky, -64, -64, 63, 0, 0);
        sky.live = true;
        var live = StyleCScene.capture(sky, -64, -64, 63, 0, 0);
        assertArrayEquals(ref.layers, live.layers);
        assertArrayEquals(ref.low, live.low);
        assertEquals(ref.cells, live.cells);
        assertEquals(ref.rain, live.rain);
    }
}
