package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.FunnelGeometry.Mesh;
import org.realisticworldgen.client.clouds.FunnelGeometry.Params;
import org.realisticworldgen.client.clouds.FunnelGeometry.Scene;

import static org.junit.jupiter.api.Assertions.*;

class FunnelCondensationTests {
    private static Params storm() {
        Params p = new Params();
        p.id = 847;
        p.rc = 36;
        p.vmax = 66;
        p.baseY = 214;
        p.spin = 1.3;
        p.time = 41;
        return p;
    }

    private static Mesh band(Params p) {
        Scene scene = new Scene();
        FunnelGeometryE.build(p, scene);
        return scene.layers[FunnelGeometry.BAND];
    }

    @Test void lipIsIrregularAndSharedAroundTheWholeTurn() {
        Params p = storm();
        // Camera on the axis so the renderer retains even the back facets.
        for (int facets : new int[]{16, 12, 8}) {
            Mesh m = band(p);
            assertTrue(m.quads >= facets);
            int start = 4 * (m.quads - facets);
            double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
            for (int j = 0; j < facets; j++) {
                int right = start + j * 4 + 2;
                int next = start + ((j + 1) % facets) * 4 + 3;
                assertEquals(m.x[right], m.x[next]);
                assertEquals(m.y[right], m.y[next]);
                assertEquals(m.z[right], m.z[next]);
                min = Math.min(min, m.y[right]);
                max = Math.max(max, m.y[right]);
            }
            assertTrue(max - min > 1, "flat condensation line at tier " + p.tier);
            assertTrue(max <= p.baseY);
            p.tier++;
        }
    }

    @Test void aFormingFunnelStaysAnchoredAndCannotOverrunTheDeck() {
        Params p = storm();
        p.cz = 320;
        for (double reach : new double[]{.03, .25, 1}) {
            p.reach = reach;
            double drop = FunnelGeometryE.moundDrop(p, p.baseY - p.groundY);
            double neck = Math.min(p.baseY, FunnelDeck.joinY(p) - .48 * drop);
            double height = (neck - p.groundY) * reach;
            Mesh m = band(p);
            assertTrue(m.quads > 0);
            assertEquals(neck - height, m.y[0], 1e-4);
            for (int i = 0; i < m.quads * 4; i += 4) {
                assertTrue(m.y[i] < m.y[i + 3] && m.y[i + 1] < m.y[i + 2]);
                assertTrue(Math.max(m.y[i + 2], m.y[i + 3]) <= Math.min(p.baseY, neck + .075 * height) + 1e-4);
            }
        }
    }

    @Test void bothSpinDirectionsStayContinuousAcrossATickAndRepeatOnPause() {
        Params p = storm();
        for (int sense : new int[]{1, -1}) {
            p.sense = sense;
            p.spin = 1.3;
            p.time = 40.999999;
            Mesh before = band(p);
            p.time = 41.000001;
            p.spin += .000005;
            Mesh after = band(p);
            Mesh paused = band(p);
            assertEquals(before.quads, after.quads);
            assertEquals(after.quads, paused.quads);
            for (int i = 0; i < after.quads * 4; i++) {
                assertEquals(before.y[i], after.y[i], .001);
                assertEquals(after.y[i], paused.y[i]);
            }
        }
    }
}
