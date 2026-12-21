package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.FunnelGeometry.Mesh;
import org.realisticworldgen.client.clouds.FunnelGeometry.Params;
import org.realisticworldgen.client.clouds.FunnelGeometry.Scene;

import static org.junit.jupiter.api.Assertions.*;

class FunnelJoinTests {
    private static Params storm(int tier, int id) {
        Params p = new Params();
        p.id = id;
        p.tier = tier;
        p.cz = new int[]{360, 420, 1080}[tier];
        p.camY = 280;
        p.groundY = 64;
        p.baseY = 190;
        p.vmax = 67;
        p.rc = 30;
        p.spin = 3.7;
        p.vz = 1.5;
        p.depthFar = 40000;
        return p;
    }

    @Test void broadShoulderReachesIntoTheDeckWithoutASpike() {
        Scene s = new Scene();
        for (int tier = 0; tier < 3; tier++) for (int id : new int[]{847, 1022, 1030}) {
            Params p = storm(tier, id);
            s.clear();
            FunnelGeometryE.build(p, s);
            Mesh m = s.layers[FunnelGeometry.WALL];
            double join = FunnelDeck.joinY(p);
            double drop = FunnelGeometryE.moundDrop(p, p.baseY - p.groundY);
            int columns = 0, high = 0;
            for (int i = 0; i < m.quads * 4; i += 4) {
                double y = m.y[i] + p.camY;
                if (m.y[i] != m.y[i + 2] || y < join - .001) continue;
                columns++;
                if (y >= join + .22 * drop) high++;
                assertTrue(y < join + .60 * drop);
            }
            assertTrue(high > .33 * columns && high < .70 * columns, tier + " " + high + "/" + columns);
            assertTrue(s.total <= FunnelGeometryE.EST[tier]);
        }
    }

    @Test void foldedSidesFaceTheCameraAboveAndBelowTheJoin() {
        Scene s = new Scene();
        for (int tier = 0; tier < 3; tier++) for (int angle = 0; angle < 8; angle++) {
            Params p = storm(tier, 847);
            p.spin = angle * 1.27;
            p.camY = angle % 2 == 0 ? 84 : 312;
            s.clear();
            FunnelGeometryE.build(p, s);
            Mesh m = s.layers[FunnelGeometry.WALL];
            int tilted = 0;
            for (int i = 0; i < m.quads * 4; i += 4) {
                if (m.y[i] == m.y[i + 2]) continue;
                double dx = m.x[i + 1] - m.x[i], dz = m.z[i + 1] - m.z[i];
                double ux = m.x[i + 3] - m.x[i], uz = m.z[i + 3] - m.z[i];
                double dy = m.y[i + 3] - m.y[i];
                double nx = -dz * dy, ny = dz * ux - dx * uz, nz = dx * dy;
                // The emitted side is wound inward, with the camera at the origin.
                assertTrue(nx * m.x[i] + ny * m.y[i] + nz * m.z[i] >= -.01);
                if (Math.abs(ny) > .01) tilted++;
            }
            assertTrue(tilted > 0);
        }
    }
}