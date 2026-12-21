package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.FunnelGeometry.Mesh;
import org.realisticworldgen.client.clouds.FunnelGeometry.Params;
import org.realisticworldgen.client.clouds.FunnelGeometry.Scene;

import static org.junit.jupiter.api.Assertions.*;

class FunnelNeckLightTests {
    private static Mesh band(Params p) {
        Scene scene = new Scene();
        FunnelGeometryE.build(p, scene);
        return scene.layers[FunnelGeometry.BAND];
    }

    @Test void wallFlashFollowsTheJoinAndLeavesTheTipAndSilhouetteAlone() {
        Params p = new Params();
        p.id = 847;
        p.vmax = 67;
        p.stage = FunnelGeometry.FORMING;
        p.camY = 142;
        p.baseY = 214;
        for (int tier = 0; tier <= 2; tier++) {
            p.tier = tier;
            p.cz = new int[]{360, 400, 1050}[tier];
            for (double reach : new double[]{.04, .41, .92, 1}) {
                p.reach = reach;
                p.flash = 0;
                Mesh a = band(p);
                p.flash = .62;
                Mesh b = band(p);
                assertTrue(a.quads > 0);
                assertEquals(a.quads, b.quads);
                float low = a.y[0], high = a.y[0];
                for (int i = 0; i < 4 * a.quads; i++) high = Math.max(high, a.y[i]);
                for (int i = 0; i < 4 * a.quads; i++) {
                    assertEquals(a.x[i], b.x[i]);
                    assertEquals(a.y[i], b.y[i]);
                    assertEquals(a.z[i], b.z[i]);
                    assertEquals(a.argb[i] >>> 24, b.argb[i] >>> 24);
                    if (a.y[i] == high) assertTrue((b.argb[i] & 255) > (a.argb[i] & 255), "unlit join");
                    if (a.y[i] <= low + .5 * (high - low)) assertEquals(a.argb[i], b.argb[i]);
                }
            }
        }
    }

    @Test void onlyTheTornadoBandPicksUpTheCloudTint() {
        Params p = new Params();
        p.cz = 400;
        p.spin = 1.3;
        for (int kind : new int[]{FunnelGeometry.KIND_TORNADO, FunnelGeometry.KIND_WATERSPOUT}) {
            p.kind = kind;
            p.cloudRgb = 0x404040;
            Mesh grey = band(p);
            p.cloudRgb = 0x4040dd;
            Mesh blue = band(p);
            boolean changed = false;
            assertEquals(grey.quads, blue.quads);
            for (int i = 0; i < 4 * grey.quads; i++) {
                assertEquals(grey.argb[i] >>> 8, blue.argb[i] >>> 8);
                changed |= (blue.argb[i] & 255) > (grey.argb[i] & 255);
            }
            assertEquals(kind == FunnelGeometry.KIND_TORNADO, changed);
        }
    }
}