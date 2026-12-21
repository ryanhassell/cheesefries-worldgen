package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.FunnelGeometry.Mesh;
import org.realisticworldgen.client.clouds.FunnelGeometry.Params;
import org.realisticworldgen.client.clouds.FunnelGeometry.Scene;

import static org.junit.jupiter.api.Assertions.*;

class FunnelLoweringTests {
    private static Params storm() {
        Params p = new Params();
        p.id = 847;
        p.vx = 30;
        p.vmax = 76;
        p.rc = 14;
        p.camY = 70;
        p.cz = 200;
        p.spin = 3;
        p.depthFar = 40_000;
        return p;
    }

    private static Scene draw(Params p, boolean voxel) {
        Scene s = new Scene();
        if (voxel) FunnelGeometryE.build(p, s);
        else FunnelGeometry.build(p, s);
        assertTrue(s.total < FunnelGeometry.MAX_QUADS);
        return s;
    }

    private static double high(Mesh m) {
        double y = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < m.quads * 4; i++) y = Math.max(y, m.y[i]);
        return y;
    }

    @Test void bothLooksJoinTheLowerOfParentAndRainDeckAtEveryDistance() {
        LayerStack layers = new LayerStack().clear(64);
        layers.lowType = LayerStack.STRATOCUMULUS;
        layers.lowCover = .8f;
        layers.lowBaseY = 165;
        for (boolean voxel : new boolean[]{false, true}) for (int tier = 0; tier <= 3; tier++) {
            Params p = storm();
            p.tier = tier;
            p.cz = new int[]{150, 500, 1600, 6500}[tier];
            for (double deck : new double[]{FunnelDeck.mapDeckBase(layers), Double.NaN, 310}) {
                FunnelGeometryE.fillShape(p, 64, 64, 225, deck, voxel);
                double base = deck == 165 ? 165 : 225;
                assertEquals(base == 165 ? 163 : 225, p.baseY);
                Scene s = draw(p, voxel);
                Mesh wall = s.layers[FunnelGeometry.WALL];
                assertTrue(high(wall) + p.camY >= base, "rim must overlap the deck");
                assertTrue(high(wall) + p.camY < base + 36, "no distant spike above the deck");
                assertTrue(high(s.layers[FunnelGeometry.BAND]) + p.camY <= base, "neck crosses base");
            }
        }
    }

    @Test void entireTexturedThroatEntersTheLeaningFunnelEvenWhileItIsForming() {
        for (double reach : new double[]{.05, .4, 1}) {
            Params p = storm();
            p.reach = reach;
            p.stage = reach < 1 ? FunnelGeometry.FORMING : FunnelGeometry.MATURE;
            Mesh wall = draw(p, false).layers[FunnelGeometry.WALL];
            int n = wall.quads / 3;
            assertTrue(n >= 8);
            for (int j = 0; j < n; j++) {
                int k = (2 * n + j) * 4 + 3;
                double dy = wall.y[k] + p.camY - p.groundY;
                double dx = wall.x[k] + p.camX - p.cx - .5 * dy;
                double dz = wall.z[k] + p.camZ - p.cz;
                assertTrue(Math.hypot(dx, dz) < FunnelGeometry.radiusAt(p, dy / (p.baseY - p.groundY)));
                assertTrue(dy < p.baseY - p.groundY);
            }
        }
    }

    @Test void foldsAreSeededSeamlessAndRotateWithTheVortex() {
        assertEquals(FunnelDeck.folds(847, 0, .62), FunnelDeck.folds(847, 1, .62), 1e-10);
        assertNotEquals(FunnelDeck.folds(847, 0, .62), FunnelDeck.folds(848, 0, .62));
        for (boolean voxel : new boolean[]{false, true}) {
            Params p = storm();
            p.time = 3.999999;
            Mesh a = draw(p, voxel).layers[FunnelGeometry.WALL];
            p.time = 4.000001;
            Mesh b = draw(p, voxel).layers[FunnelGeometry.WALL];
            assertEquals(a.quads, b.quads);
            for (int i = 0; i < a.quads * 4; i++) {
                assertEquals(a.x[i], b.x[i], .001);
                assertEquals(a.z[i], b.z[i], .001);
                assertEquals(a.y[i], b.y[i], .001);
            }
            p.sense = -1;
            Mesh reverse = draw(p, voxel).layers[FunnelGeometry.WALL];
            assertTrue(Math.hypot(a.x[0] - reverse.x[0], a.z[0] - reverse.z[0]) > 1);
            p.spin *= -1;
            Mesh same = draw(p, voxel).layers[FunnelGeometry.WALL];
            assertEquals(b.x[0], same.x[0]);
            assertEquals(b.z[0], same.z[0]);
        }
    }

    @Test void noDetachedWallWithoutAVisibleFunnelAndNoFalseHighBase() {
        for (boolean voxel : new boolean[]{false, true}) {
            Params p = storm();
            FunnelGeometryE.fillShape(p, -140, 64, 81, Double.NaN, voxel);
            assertEquals(84, p.baseY);
            p.reach = 0;
            assertEquals(0, draw(p, voxel).layers[FunnelGeometry.WALL].quads);
            p.reach = 1;
            p.alpha = 0;
            assertEquals(0, draw(p, voxel).total);
        }
    }
}