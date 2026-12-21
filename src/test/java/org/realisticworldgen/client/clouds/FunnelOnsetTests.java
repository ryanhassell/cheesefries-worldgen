package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.FunnelGeometry.Mesh;
import org.realisticworldgen.client.clouds.FunnelGeometry.Params;
import org.realisticworldgen.client.clouds.FunnelGeometry.Scene;

import static org.junit.jupiter.api.Assertions.*;

class FunnelOnsetTests {
    private static Params tornado(int tier) {
        Params p = new Params();
        p.stage = FunnelGeometry.FORMING;
        p.id = 847;
        p.tier = tier;
        p.cz = new int[]{360, 600, 1200}[tier];
        p.camY = 142;
        p.baseY = 214;
        p.rc = 38;
        p.vz = 1.6;
        p.vmax = 67;
        return p;
    }

    private static Scene render(Params p, double reach) {
        p.reach = reach;
        Scene s = new Scene();
        FunnelGeometryE.build(p, s);
        assertTrue(s.total <= FunnelGeometryE.EST[p.tier]);
        return s;
    }

    private static double width(Mesh m) {
        double lo = Double.POSITIVE_INFINITY, hi = -lo;
        for (int i = 0; i < m.quads * 4; i++) {
            lo = Math.min(lo, m.x[i]);
            hi = Math.max(hi, m.x[i]);
        }
        return m.quads == 0 ? 0 : hi - lo;
    }

    @Test void smallLoweringIsAlreadyAttachedWhenTheFirstBandAppears() {
        // The depth-writing shader rejects alpha below .35 (90 of 255).
        for (int tier = 0; tier <= 2; tier++) {
            Params p = tornado(tier);
            assertEquals(0, render(p, .019).total);
            Scene s = render(p, .03);
            Mesh wall = s.layers[FunnelGeometry.WALL], band = s.layers[FunnelGeometry.BAND];
            assertTrue(width(band) > 0 && width(band) < width(wall));
            double low = Double.POSITIVE_INFINITY, high = -low, neck = -low;
            for (int i = 0; i < wall.quads * 4; i++) {
                if ((wall.argb[i] >>> 24) < 90) continue;
                low = Math.min(low, wall.y[i]);
                high = Math.max(high, wall.y[i]);
            }
            for (int i = 0; i < band.quads * 4; i++) neck = Math.max(neck, band.y[i]);
            assertTrue(high >= p.baseY - p.camY && low <= neck);
            assertEquals(0, s.layers[FunnelGeometry.DEBRIS].quads);
            assertEquals(0, s.layers[FunnelGeometry.SKIRT].quads);
            p.alpha = 0;
            assertEquals(0, render(p, .03).total);
        }
    }

    @Test void earlyWallExpandsWithoutSwitchingToAFullFootprint() {
        Params p = tornado(0);
        double full = width(render(p, .125).layers[FunnelGeometry.WALL]);
        double previous = 0;
        for (int i = 1; i <= 105; i++) {
            double reach = .02 + i / 1000.0;
            double w = width(render(p, reach).layers[FunnelGeometry.WALL]);
            assertTrue(w >= previous - 1e-4 && w - previous < full * .03);
            previous = w;
        }
        assertEquals(full, previous, 1e-4);
        assertEquals(full, width(render(p, 1).layers[FunnelGeometry.WALL]), 1e-4);
    }
}
