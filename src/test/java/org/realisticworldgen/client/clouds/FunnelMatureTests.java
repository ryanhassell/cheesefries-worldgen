package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.client.clouds.FunnelGeometry.*;

class FunnelMatureTests {
    private static Scene storm(int tier, double clock, int sense) {
        var p = new Params();
        p.id = 847;
        p.vmax = 67;
        p.rc = 24;
        p.stage = MATURE;
        p.baseY = 201;
        p.time = clock;
        p.spin = .24 * clock;
        p.sense = sense;
        p.camY = 69;
        p.camZ = new double[]{260, 600, 1200, 3500}[tier];
        p.tier = tier;
        for (int j = 0; j < 8; j++) p.ground8[j] = 60 + j;
        var scene = new Scene();
        FunnelGeometryE.build(p, scene);
        return scene;
    }

    private static void joined(Mesh mesh, int a, int b) {
        assertEquals(mesh.x[a], mesh.x[b], 1e-5);
        assertEquals(mesh.y[a], mesh.y[b], 1e-5);
        assertEquals(mesh.z[a], mesh.z[b], 1e-5);
        assertEquals(mesh.argb[a], mesh.argb[b], "dust seam");
    }

    @Test void bothDustLayersShareCornersOverUnevenTerrain() {
        for (int tier = 0; tier < 4; tier++) {
            var scene = storm(tier, 45, 1);
            int n = new int[]{20, 12, 8, 6}[tier];
            int seg = tier == 0 ? 3 : 2;
            for (int layer : new int[]{SKIRT, DEBRIS}) {
                var m = scene.layers[layer];
                assertEquals(n * seg, m.quads);
                for (int k = 0; k < seg; k++) for (int j = 0; j < n; j++) {
                    int i = 4 * (k * n + j);
                    int next = 4 * (k * n + (j + 1) % n);
                    joined(m, i + 1, next);
                    joined(m, i + 2, next + 3);
                    if (k + 1 < seg) joined(m, i + 3, i + 4 * n);
                }
            }
        }
    }

    @Test void grazingEdgesFadeWhileTheDustStillReadsAgainstTheFunnel() {
        var scene = storm(0, 45, -1);
        for (int layer : new int[]{DEBRIS, SKIRT}) {
            int[] colors = scene.layers[layer].argb;
            int rim = colors[0] >>> 24, front = colors[5 * 4] >>> 24;
            assertTrue(front >= 20 && rim < front / 5);
        }
    }

    @Test void recycledPuffsEnterWithoutAFullOpacityFlash() {
        long seed = FunnelGeometryE.mix(847L * 0x9E3779B97F4A7C15L + 12345);
        double period = 6 + 8 * FunnelGeometryE.hash(seed, 0, 4, 0);
        double start = (4 - FunnelGeometryE.hash(seed, 0, 3, 0)) * period;
        var fresh = storm(0, start + 1e-6, 1).layers[FunnelGeometryE.PUFF];
        var rising = storm(0, start + .1 * period, 1).layers[FunnelGeometryE.PUFF];
        assertTrue(fresh.quads > 0 && rising.quads > 0);
        assertEquals(0, fresh.argb[0] >>> 24);
        assertTrue((rising.argb[0] >>> 24) > 40);
    }

    @Test void theTextureCanLoopWithoutResettingDustColour() {
        for (int layer : new int[]{DEBRIS, SKIRT}) {
            double wrap = layer == DEBRIS ? 10 / .35 : 10 / .25;
            var a = storm(0, wrap - 1e-6, 1).layers[layer];
            var b = storm(0, wrap + 1e-6, 1).layers[layer];
            for (int i = 0; i < 4 * a.quads; i++) for (int shift = 0; shift <= 24; shift += 8) {
                int x = (a.argb[i] >>> shift) & 255, y = (b.argb[i] >>> shift) & 255;
                assertTrue(Math.abs(x - y) <= 1, "dust popped at a UV wrap");
            }
        }
    }
}