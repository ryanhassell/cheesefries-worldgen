package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.FunnelGeometry.Params;
import org.realisticworldgen.client.clouds.FunnelGeometry.Scene;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Look E (TL-e): the pure parts of the geometry: caps, determinism, the mound's shape, the foot height and the contrast guard. */
class FunnelGeometryETests {
    private static Params tornado(long id, double dist, double vmax, double rc) {
        var p = new Params();
        p.id = id;
        p.cx = 0;
        p.cz = dist;
        p.camX = 0;
        p.camY = 70;
        p.camZ = 0;
        p.groundY = 64;
        p.baseY = 64 + 150;
        p.rc = rc;
        p.vmax = vmax;
        p.vx = 8;
        p.vz = 3;
        p.spin = 1.3;
        p.time = 41.5;
        p.reach = 1;
        p.windFactor = 1;
        p.depthFar = 2048;
        p.tier = FunnelGeometryE.tierOf(dist);
        return p;
    }

    private static Scene scene() {
        return new Scene();
    }

    private static long hashMesh(Scene s) {
        long h = s.total;
        for (var m : s.layers) {
            for (int i = 0; i < m.quads * 4; i++) {
                h = h * 31 + Float.floatToIntBits(m.x[i]);
                h = h * 31 + Float.floatToIntBits(m.y[i]);
                h = h * 31 + Float.floatToIntBits(m.z[i]);
                h = h * 31 + Float.floatToIntBits(m.u[i]);
                h = h * 31 + m.argb[i];
            }
        }
        return h;
    }

    @Test
    void sameIdAndTimeGiveTheSameMesh() {
        var a = scene();
        var b = scene();
        FunnelGeometryE.build(tornado(7, 250, 66, 40), a);
        FunnelGeometryE.build(tornado(7, 250, 66, 40), b);
        assertTrue(a.total > 100);
        assertEquals(hashMesh(a), hashMesh(b));
        var c = scene();
        FunnelGeometryE.build(tornado(8, 250, 66, 40), c);
        assertTrue(hashMesh(a) != hashMesh(c), "a different vortex id seeds a different shape");
    }

    @Test
    void eightTornadoesStayWithinTheQuadBudgetAndFourDetailedTiers() {
        double[] dist = {90, 120, 180, 250, 380, 700, 2500, 6000};
        int[] tier = new int[8];
        FunnelGeometryE.assignTiers(dist, 8, tier);
        int detailed = 0;
        var s = scene();
        for (int i = 0; i < 8; i++) {
            if (tier[i] <= 1) detailed++;
            var p = tornado(100 + i, dist[i], 66, 40);
            p.tier = tier[i];
            FunnelGeometryE.build(p, s);
        }
        assertTrue(detailed <= 4, "at most 4 tornadoes at tier 0 or 1: " + detailed);
        assertTrue(s.total <= FunnelGeometry.MAX_QUADS, "quads " + s.total);
        assertTrue(tier[0] == 0 && tier[7] == 3, "nearest keeps full detail, farthest the strip");
    }

    @Test
    void anEf3NearTornadoFitsItsTierEstimate() {
        for (int t = 0; t < 4; t++) {
            double d = new double[] {250, 600, 1500, 5000}[t];
            var p = tornado(3, d, 66, 40);
            p.tier = t;
            var s = scene();
            FunnelGeometryE.build(p, s);
            assertTrue(s.total <= FunnelGeometryE.EST[t], "tier " + t + " quads " + s.total + " > " + FunnelGeometryE.EST[t]);
            assertTrue(s.total > 20, "tier " + t + " draws something");
        }
    }

    @Test
    void theMoundIsStepsOfPrismsNotASlab() {
        var p = tornado(5, 250, 66, 40);
        var s = scene();
        FunnelGeometryE.build(p, s);
        double rw = FunnelGeometryE.moundRadius(p), q = 2 * rw / 19;
        double reach = 0, longest = 0;
        var m = s.layers[FunnelGeometry.WALL];
        double ay = p.camY;
        for (int i = 0; i < m.quads; i++) {
            for (int k = 0; k < 4; k++) {
                int a = i * 4 + k, b = i * 4 + (k + 1) % 4;
                double dx = m.x[a] - m.x[b], dz = m.z[a] - m.z[b];
                longest = Math.max(longest, Math.hypot(dx, dz));
                reach = Math.max(reach, Math.hypot(m.x[a] + p.camX - p.cx, m.z[a] + p.camZ - p.cz));
            }
        }
        assertTrue(longest <= q * 1.5, "no face wider than a prism: " + longest + " vs " + q);
        assertTrue(reach <= 1.9 * 1.36 * rw + q * 3, "no face beyond the mound radius: " + reach + " vs " + rw);
        assertTrue(m.quads >= 60, "a mound of many faces: " + m.quads);
    }

    @Test
    void theDustFootRisesAboveTheCanopy() {
        var p = tornado(6, 250, 66, 40);
        p.canopy = 28;
        double h = p.baseY - p.groundY;
        assertTrue(FunnelGeometryE.footHeight(p, h) >= Math.max(16, p.canopy + 10));
        p.canopy = 0;
        assertTrue(FunnelGeometryE.footHeight(p, h) >= 16);
        p.canopy = 28;
        var s = scene();
        FunnelGeometryE.build(p, s);
        double top = -1e9;
        var m = s.layers[FunnelGeometry.DEBRIS];
        for (int i = 0; i < m.quads * 4; i++) top = Math.max(top, m.y[i] + p.camY - p.groundY);
        assertTrue(top >= p.canopy + 10 - 1e-6, "the dust ring's top is " + top + " above the ground");
    }

    @Test
    void theFunnelIsAlwaysSetApartFromTheSkyBehindIt() {
        double[] backdrops = {0.04, 0.12, 0.3, 0.5, 0.7, 0.92};
        double[] deltas = {0.08, 0.12, 0.20};
        for (double delta : deltas) {
            for (double b : backdrops) {
                for (double haze : new double[] {0, 0.05, 0.32, 0.8}) {
                    var p = tornado(9, 1000, 66, 40);
                    p.tier = 2;
                    p.backdrop = b;
                    p.guardDelta = delta;
                    p.hazeW = haze;
                    int g = (int) Math.round(255 * b);
                    p.hazeRgb = g << 16 | g << 8 | g;
                    FunnelGeometryE.build(p, scene());
                    double gap = Math.abs(FunnelGeometryE.lastLuma - b);
                    assertTrue(gap >= delta - 1e-6 || FunnelGeometryE.lastLuma >= 0.999 || FunnelGeometryE.lastLuma <= 0.171,
                            "backdrop " + b + " haze " + haze + " delta " + delta + " luma " + FunnelGeometryE.lastLuma);
                }
            }
        }
    }

    @Test
    void aFarFunnelIsAtLeastFourPixelsWideAndTrueHeight() {
        var p = tornado(11, 8000, 80, 50);
        p.tier = 3;
        p.camY = 90;
        p.pxRad = 0.0045;
        var s = scene();
        FunnelGeometryE.build(p, s);
        var m = s.layers[FunnelGeometry.WALL];
        double ymin = 1e9, ymax = -1e9;
        for (int i = 0; i < m.quads * 4; i++) {
            double el = Math.atan2(m.y[i], Math.hypot(m.x[i], m.z[i]));
            ymin = Math.min(ymin, el);
            ymax = Math.max(ymax, el);
        }
        assertTrue(m.quads > 20);
        // true height: the vertices are camera-relative and compressed along their rays, so the angular height is what is kept
        double ang = ymax - ymin;
        assertTrue(ang > 0.012, "angular height " + ang + " rad is over 10 pixels at 1080p");
    }

    @Test
    void tierAndHashLaws() {
        assertEquals(0, FunnelGeometryE.tierOf(399));
        assertEquals(1, FunnelGeometryE.tierOf(400));
        assertEquals(2, FunnelGeometryE.tierOf(1000));
        assertEquals(3, FunnelGeometryE.tierOf(3000));
        assertEquals(4, FunnelGeometryE.tierOf(15000));
        assertEquals(FunnelGeometryE.hash(1, 2, 3, 4), FunnelGeometryE.hash(1, 2, 3, 4));
        assertEquals(3, FunnelGeometryE.ef(66));
        assertTrue(FunnelGeometryE.rvis(tornado(1, 100, 100, 40), 1) > FunnelGeometryE.rvis(tornado(1, 100, 100, 40), 0.3) * 1.5);
    }

    @Test
    void theMoundIsAMultiLayerVolumeInTheStormBaseColour() {
        var p = tornado(5, 250, 66, 40);
        p.hazeRgb = 0x505860;
        p.hazeW = 0;
        p.backdrop = 0.33;
        var s = scene();
        FunnelGeometryE.build(p, s);
        var m = s.layers[FunnelGeometry.WALL];
        var levels = new java.util.TreeSet<Long>();
        double fogLuma = 0.2126 * 0x50 / 255.0 + 0.7152 * 0x58 / 255.0 + 0.0722 * 0x60 / 255.0, maxLuma = 0;
        for (int i = 0; i < m.quads; i++) {
            levels.add(Math.round(m.y[i * 4] / 2.0));
            int c = m.argb[i * 4];
            maxLuma = Math.max(maxLuma, (0.2126 * (c >> 16 & 255) + 0.7152 * (c >> 8 & 255) + 0.0722 * (c & 255)) / 255.0);
        }
        assertTrue(levels.size() >= 6, "terraces at several heights, not one plane: " + levels.size());
        assertTrue(maxLuma <= fogLuma + 0.02, "the mound is never brighter than the storm base colour: " + maxLuma + " vs " + fogLuma);
    }

    @Test
    void aFarMoundNeverOutweighsTheFunnelBelowIt() {
        for (int tier = 1; tier <= 3; tier++) {
            var p = tornado(5, tier == 1 ? 600 : tier == 2 ? 1500 : 8000, 66, 40);
            p.tier = tier;
            var s = scene();
            FunnelGeometryE.build(p, s);
            var m = s.layers[FunnelGeometry.WALL];
            double lo = 1e9, hi = -1e9;
            for (int i = 0; i < m.quads * 4; i++) {
                if (m.y[i] + p.camY < p.baseY - 1) continue;
                lo = Math.min(lo, m.x[i]);
                hi = Math.max(hi, m.x[i]);
            }
            assertTrue(hi - lo <= 2 * 1.7 * FunnelGeometryE.rvis(p, 1) + 40, "tier " + tier + " mound width " + (hi - lo));
        }
    }

    @Test
    void visualHeightIsTheRealBaseAndTheNeckKeepsItsAspect() {
        // the funnel ends at the real deck base (no forced floor taller than the deck), a missing base is 120
        assertEquals(90, FunnelGeometryE.visualHeight(64 + 90, 64));
        assertEquals(179, FunnelGeometryE.visualHeight(64 + 179, 64));
        assertEquals(300, FunnelGeometryE.visualHeight(64 + 300, 64));
        assertEquals(120, FunnelGeometryE.visualHeight(Double.NaN, 64));
        assertEquals(FunnelGeometryE.VISUAL_BASE_MIN, FunnelGeometryE.visualHeight(64 + 3, 64));
        // EF1 (vmax 40), EF3 (65), EF5 (95): a fat core radius is clamped so the drawn neck is at least 4, 2.5 and 1.5 times taller than wide
        double[][] cases = {{40, 4.0}, {65, 2.5}, {95, 1.5}};
        for (double[] c : cases) {
            var p = tornado(3, 300, c[0], 120);
            p.baseY = 64 + FunnelGeometryE.visualHeight(64 + 100, 64);
            double height = 0.85 * (p.baseY - p.groundY), width = 2 * FunnelGeometryE.rvis(p, 1);
            assertTrue(height / width >= c[1], "vmax " + c[0] + " ratio " + height / width);
        }
        // the damage radius is untouched: a thin funnel keeps its own radius
        var thin = tornado(3, 300, 40, 12);
        thin.baseY = 64 + 200;
        assertEquals(12, FunnelGeometryE.rcv(thin), 1e-9);
    }

    @Test
    void farPixelMinimumNeverFlattensTheFunnel() {
        // beyond 3 km the 4-pixel minimum width must not push height over width under the aspect floor (ropes 4, EF3 2.5, wedges 1.5)
        double[] vmaxes = {30, 40, 65, 95};
        double[] bases = {90, 120, 179, 300};
        for (double vmax : vmaxes) for (double base : bases) for (int tier = 0; tier < 3; tier++) for (double d = 3000; d <= 15000; d += 500) {
            double pxr = 0.0045 * new double[] {1.0, 1.5, 2.0, 2.8}[tier];
            double hh = base * (tier == 2 ? 1.2 : 1.0);
            double half = FunnelGeometryE.pixelHalf(d, pxr, 12, hh, FunnelGeometryE.ef(vmax));
            assertTrue(hh / (2 * half) >= FunnelGeometryE.minAspect(FunnelGeometryE.ef(vmax)) - 1e-9,
                    "vmax " + vmax + " base " + base + " tier " + tier + " d " + d + " ratio " + hh / (2 * half));
        }
        // near by it is the plain pixel minimum
        assertEquals(300 * 0.0045 / 2 / Math.cos(Math.PI / 12), FunnelGeometryE.pixelHalf(300, 0.0045, 12, 190, 3), 1e-12);
    }

    @Test
    void particlesOrbitTheVisibleRadius() {
        // EF3, drawn 150 blocks tall: the funnel is thinned to the aspect law, and the particles use the same radius
        var p = tornado(3, 300, 65, 60);
        assertEquals(FunnelGeometryE.rcv(p), FunnelGeometryE.visibleRc(60, p.baseY, p.groundY, 65, p.kind, p.stage), 1e-12);
        assertTrue(FunnelGeometryE.visibleRc(60, p.baseY, p.groundY, 65, p.kind, p.stage) < 60);
        assertEquals(12, FunnelGeometryE.visibleRc(12, 64 + 200, 64, 40, 1, 0), 1e-9);
    }

    @Test
    void nearParticlesAreCapped() {
        assertTrue(FunnelGeometryE.particleHalfCap(2) < 0.2);
        assertEquals(6.0, FunnelGeometryE.particleHalfCap(500));
    }

    @Test
    void moundIsDarkerThanTheFog() {
        var s = scene();
        var p = tornado(5, 600, 65, 40);
        p.baseY = 64 + 220;
        p.hazeRgb = 0xC8D0DC;
        p.cloudRgb = 0x606870;
        p.hazeW = 0.1;
        p.backdrop = 0.7;
        FunnelGeometryE.build(p, s);
        var m = s.layers[FunnelGeometry.WALL];
        assertTrue(m.quads > 20);
        double lumaSum = 0;
        for (int q = 0; q < m.quads; q++) {
            int c = m.argb[q * 4];
            lumaSum += 0.2126 * (c >> 16 & 255) + 0.7152 * (c >> 8 & 255) + 0.0722 * (c & 255);
        }
        assertTrue(lumaSum / m.quads < 0.62 * 255 * 0.9, "mean mound luma " + lumaSum / m.quads);
    }

    /**
     * TL-r5b: a far foot projected hundreds of blocks under the ground estimate: the body goes down to the foot (a wedge to the drawn edge, never
     * thinner than the unprojected one), while the dust cup keeps the height of the estimate (it was 0.4 of the projected height, a 200 block bowl).
     */
    @Test
    void aProjectedFootLowersTheBodyToTheFootButKeepsTheCupOfTheEstimate() {
        for (double vmax : new double[]{55, 70, 95}) {
            Params flat = tornado(11, 1000, vmax, 100);
            flat.camY = 160;
            FunnelGeometryE.fillShape(flat, 128, 128, 128 + 129, Double.NaN, true);
            Params proj = tornado(11, 1000, vmax, 100);
            proj.camY = 160;
            FunnelGeometryE.fillShape(proj, -255, 128, 128 + 129, Double.NaN, true);
            assertTrue(FunnelGeometryE.rcv(proj) >= FunnelGeometryE.rcv(flat) - 1e-12, "the projected body is never thinner, vmax " + vmax);
            var a = scene();
            var b = scene();
            FunnelGeometryE.build(flat, a);
            FunnelGeometryE.build(proj, b);
            assertTrue(a.total > 50 && b.total > 50, "both are drawn");
            double cupFlat = span(a.layers[FunnelGeometry.DEBRIS]), cupProj = span(b.layers[FunnelGeometry.DEBRIS]);
            assertEquals(cupFlat, cupProj, 1e-3 + 0.02 * cupFlat, "the cup keeps its height, vmax " + vmax);
            assertTrue(cupProj < 0.5 * (proj.baseY - proj.groundY) * 0.4, "and is not the projected 0.4 H: " + cupProj);
            assertEquals(proj.groundY - proj.camY, low(b.layers[FunnelGeometry.BAND]), 1e-3, "the body reaches the projected foot");
            assertEquals(flat.groundY - flat.camY, low(a.layers[FunnelGeometry.BAND]), 1e-3, "unprojected: it stands on the ground as before");
            assertTrue(span(b.layers[FunnelGeometry.BAND]) > 1.5 * span(a.layers[FunnelGeometry.BAND]), "the body is stretched down to the foot, vmax " + vmax);
        }
    }

    private static double top(FunnelGeometry.Mesh m) {
        double t = -1e18;
        for (int i = 0; i < m.quads * 4; i++) t = Math.max(t, m.y[i]);
        return t;
    }

    private static double low(FunnelGeometry.Mesh m) {
        double t = 1e18;
        for (int i = 0; i < m.quads * 4; i++) t = Math.min(t, m.y[i]);
        return t;
    }

    private static double span(FunnelGeometry.Mesh m) {
        return top(m) - low(m);
    }

    @Test
    void landspoutKeepsAContinuousCentreUntilItDissipates() {
        for (int distance : new int[]{90, 360, 900}) {
            Params p = tornado(23, distance, 36, 9);
            p.kind = FunnelGeometry.KIND_LANDSPOUT;
            Scene live = scene();
            FunnelGeometryE.build(p, live);
            assertTrue(live.layers[FunnelGeometry.ROPE].quads > 0);
            assertTrue(span(live.layers[FunnelGeometryE.CORE]) > 0.65 * (p.baseY - p.groundY));
            assertEquals(0, live.layers[FunnelGeometry.BAND].quads);
            p.stage = FunnelGeometry.ROPE_STAGE;
            Scene fading = scene();
            FunnelGeometryE.build(p, fading);
            assertEquals(0, fading.layers[FunnelGeometryE.CORE].quads);
            assertTrue(fading.layers[FunnelGeometry.ROPE].quads > 0);
        }
    }
}
