package org.realisticworldgen.client;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudOptionValues.CloudStyle;
import org.realisticworldgen.client.clouds.FunnelGeometry;
import org.realisticworldgen.client.clouds.FunnelGeometryE;

import static org.junit.jupiter.api.Assertions.*;

class FunnelShelfTests {
    private static final double DECK = 316.05670166015625;

    private static VortexFeed.Item item(double deck) {
        var it = new VortexFeed.Item();
        it.kind = FunnelGeometry.KIND_TORNADO;
        it.baseY = 257.75;
        it.deckBaseY = deck;
        it.followCollar();
        return it;
    }

    private static FunnelGeometry.Params recorded() {
        var p = new FunnelGeometry.Params();
        p.id = 3539628388L;
        p.cx = -8327.060546875;
        p.cz = -10702.6669921875;
        p.camX = -9590;
        p.camZ = -10823;
        p.camY = 129.62;
        p.tier = 2;
        p.vx = 1.25;
        p.vmax = 36;
        p.rc = 20;
        p.reach = 1;
        p.spin = 23.6075;
        p.time = 55.15;
        p.pxRad = 4 * Math.toRadians(70) / 840;
        FunnelGeometryE.fillShape(p, 118, 128, 257.75, DECK, 1);
        return p;
    }

    private static double extreme(FunnelGeometry.Mesh m, boolean high) {
        double end = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 4 * m.quads; i++) end = Math.max(end, high ? m.y[i] : -m.y[i]);
        return high ? end : -end;
    }

    @Test void raisedShelfClosesTheRecordedGapWithoutMovingTheMatureBody() {
        var p = recorded();
        var before = new FunnelGeometry.Scene();
        var after = new FunnelGeometry.Scene();
        FunnelGeometryE.build(p, before);
        double rise = item(DECK).collar(1, 1268.66, 2048);
        FunnelGeometryE.build(p, after, rise);
        assertTrue(extreme(before.layers[FunnelGeometry.WALL], true) + p.camY < DECK - 40);
        assertEquals(DECK + 4, extreme(after.layers[FunnelGeometry.WALL], true) + p.camY, .001);
        assertEquals(before.total, after.total);
        for (int layer = 0; layer < before.layers.length; layer++) {
            if (layer == FunnelGeometry.WALL) continue;
            var a = before.layers[layer];
            var b = after.layers[layer];
            assertEquals(a.quads, b.quads);
            for (int i = 0; i < 4 * a.quads; i++) {
                assertEquals(a.x[i], b.x[i]);
                assertEquals(a.y[i], b.y[i]);
                assertEquals(a.z[i], b.z[i]);
                assertEquals(a.argb[i], b.argb[i]);
            }
        }
    }

    @Test void growthAndWeakeningRemainAttachedAcrossNearbyDetailLevels() {
        var p = recorded();
        var s = new FunnelGeometry.Scene();
        for (int tier = 0; tier <= 2; tier++) {
            p.tier = tier;
            p.camX = p.cx - new int[]{330, 700, 1260}[tier];
            for (double reach : new double[]{.019, .03, .06, .125, .5, 1}) {
                p.reach = reach;
                p.stage = reach == 1 ? FunnelGeometry.ROPE_STAGE : FunnelGeometry.FORMING;
                p.windFactor = reach == 1 ? .35 : 1;
                s.clear();
                FunnelGeometryE.build(p, s, DECK - p.baseY);
                if (reach < .02) {
                    assertEquals(0, s.total);
                    continue;
                }
                var wall = s.layers[FunnelGeometry.WALL];
                var body = s.layers[reach == 1 ? FunnelGeometry.ROPE : FunnelGeometry.BAND];
                assertTrue(extreme(wall, true) + p.camY >= DECK);
                assertTrue(extreme(body, true) >= extreme(wall, false));
                assertTrue(s.total <= FunnelGeometryE.EST[tier]);
            }
        }
    }

    @Test void coverLossAndReentryAreBoundedWithoutHoldingOldWeather() {
        var it = item(DECK);
        double prior = it.collar(1, 500, 2048);
        for (double layer : new double[]{Double.NaN, DECK, 500, DECK, 240}) {
            it.deckBaseY = layer;
            for (int i = 0; i < 22; i++) {
                it.followCollar();
                double now = it.collar(1, 500, 2048);
                assertTrue(Math.abs(now - prior) <= 3);
                assertEquals((now + prior) / 2, it.collar(.5f, 500, 2048), 1e-6);
                prior = now;
            }
            assertEquals(layer == DECK ? DECK - it.baseY : 0, prior);
        }
        assertEquals(0, item(Double.NaN).collar(1, 500, 2048));
    }

    @Test void onlySolidCloudStylesWithinTheirHorizontalRangeUseTheShelf() {
        var it = item(DECK);
        for (var style : CloudStyle.values()) {
            assertEquals(0, VortexFeed.collarEnd(style, 0));
            double end = VortexFeed.collarEnd(style, 2048);
            double near = it.collar(1, 1269, end);
            assertEquals(style == CloudStyle.SOFT_VOLUMETRIC ? 0 : DECK - it.baseY, near);
            assertEquals(near * .5, it.collar(1, 1792, end));
            assertEquals(0, it.collar(1, 2048, end));
        }
        assertEquals(0, VortexFeed.collarEnd(null, 2048));
        for (int kind : new int[]{FunnelGeometry.KIND_WATERSPOUT, FunnelGeometry.KIND_BAND, FunnelGeometry.KIND_LANDSPOUT}) {
            it.kind = kind;
            assertEquals(0, it.collar(1, 250, 2048));
        }
    }

    @Test void fallbackOnHighTerrainCannotCarryTheOldValleyLift() {
        var it = item(321.22);
        assertTrue(it.collar(1, 1269, 2048) > 60);
        it.groundSrc = 1;
        it.groundY = 672;
        it.deckBaseY = 846;
        it.followCollar();
        var p = recorded();
        FunnelGeometryE.fillShape(p, 662.24, it.groundY, it.baseY, it.deckBaseY, it.groundSrc);
        assertEquals(792, p.baseY);
        p.camY = 673.62;
        for (float t : new float[]{0, .5f, 1}) {
            var scene = new FunnelGeometry.Scene();
            FunnelGeometryE.build(p, scene, it.collar(t, 1269, 2048));
            assertTrue(scene.total > 0);
            assertTrue(extreme(scene.layers[FunnelGeometry.WALL], true) + p.camY < it.deckBaseY);
        }
        it.groundY = 128;
        it.deckBaseY = DECK;
        it.followCollar();
        assertEquals(0, it.collar(0, 1269, 2048));
        assertEquals(3, it.collar(1, 1269, 2048));
    }
}
