package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.FunnelGeometry.Mesh;
import org.realisticworldgen.client.clouds.FunnelGeometry.Params;
import org.realisticworldgen.client.clouds.FunnelGeometry.Scene;

import static org.junit.jupiter.api.Assertions.*;

class FunnelTaperTests {
    private static final double[] WINDS = {33, 43.5, 55, 67, 81.5, 92.5};

    private static Params storm(double wind) {
        var p = new Params();
        p.id = 847;
        p.vmax = wind;
        p.rc = 38;
        p.baseY = 214;
        p.camY = 88;
        p.cz = 300;
        p.time = 53;
        p.spin = 2;
        return p;
    }

    // Span of a horizontal cut through the emitted camera-facing shell.
    private static double span(Params p, int layer, double fraction) {
        var s = new Scene();
        FunnelGeometryE.build(p, s);
        Mesh m = s.layers[layer];
        assertTrue(m.quads > 0 && s.total < FunnelGeometry.MAX_QUADS);
        double bottom = Double.POSITIVE_INFINITY, top = -bottom;
        for (int i = 0; i < 4 * m.quads; i++) {
            bottom = Math.min(bottom, m.y[i]);
            top = Math.max(top, m.y[i]);
        }
        double y = bottom + fraction * (top - bottom);
        double left = Double.POSITIVE_INFINITY, right = -left;
        for (int i = 0; i < 4 * m.quads; i += 4) {
            if (y < m.y[i] || y > m.y[i + 2]) continue;
            double t = (y - m.y[i]) / (m.y[i + 2] - m.y[i]);
            for (int edge = 0; edge < 2; edge++) {
                double x = (1 - t) * m.x[i + edge] + t * m.x[i + 3 - edge];
                left = Math.min(left, x);
                right = Math.max(right, x);
            }
        }
        assertTrue(right > left);
        return right - left;
    }

    @Test void fullerFeetCarryIntoTheMiddleWithoutChangingTheNeck() {
        for (double wind : WINDS) {
            var p = storm(wind);
            double neck = 1.15 * FunnelGeometryE.rcv(p);
            double low = 1, high = 0, narrow = 0, wide = 0;
            for (p.id = 1000; p.id < 1064; p.id++) {
                double foot = FunnelGeometryE.rvis(p, 0);
                double middle = FunnelGeometryE.rvis(p, .5);
                assertEquals(neck, FunnelGeometryE.rvis(p, 1), 1e-9);
                assertTrue(foot < middle && middle < neck);
                if (foot / neck < low) {
                    low = foot / neck;
                    narrow = middle / neck;
                }
                if (foot / neck > high) {
                    high = foot / neck;
                    wide = middle / neck;
                }
            }
            assertTrue(wide > narrow + .12, "lost trunk variation at wind " + wind);
            if (wind >= 75) assertTrue(wide > .60, "wedge pinched above its skirt");
        }
    }

    @Test void aLightTornadoRopesOutWithoutExpandingItsCore() {
        for (int ef = 0; ef <= 2; ef++) {
            var p = storm(WINDS[ef]);
            double body = span(p, FunnelGeometry.BAND, .5);
            double core = FunnelGeometryE.rcv(p);
            p.stage = FunnelGeometry.ROPE_STAGE;
            assertEquals(core, FunnelGeometryE.rcv(p), 1e-9);
            double rope = span(p, FunnelGeometry.ROPE, .5);
            assertTrue(rope < body * .80, "rope widened at EF" + ef);
            p.vmax = 12;
            p.windFactor = 0;
            assertTrue(span(p, FunnelGeometry.ROPE, .5) < rope);
        }
    }

    @Test void theStrongestTrunksRemainBroaderThanConesAcrossDetailLevels() {
        for (double d : new double[]{300, 650, 1100}) {
            var p = storm(WINDS[3]);
            p.cz = d;
            p.tier = FunnelGeometryE.tierOf(d);
            double cone = span(p, FunnelGeometry.BAND, .5);
            p.vmax = WINDS[5];
            double wedge = span(p, FunnelGeometry.BAND, .5);
            assertTrue(wedge > 1.65 * cone);
            assertTrue(wedge < span(p, FunnelGeometry.BAND, .94));
            // Two persistent shapes at the same rating, wind and time.
            p.id = 1022;
            double slim = span(p, FunnelGeometry.BAND, .5);
            p.id = 1030;
            assertTrue(span(p, FunnelGeometry.BAND, .5) > 1.2 * slim);
        }
    }
}
