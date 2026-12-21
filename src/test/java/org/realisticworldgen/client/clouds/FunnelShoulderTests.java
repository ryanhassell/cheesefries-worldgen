package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.FunnelGeometry.Params;
import org.realisticworldgen.client.clouds.FunnelGeometry.Scene;

import static org.junit.jupiter.api.Assertions.*;

class FunnelShoulderTests {
    private static Params storm(int tier, int id) {
        Params p = new Params();
        p.id = id;
        p.tier = tier;
        p.cz = new int[]{320, 480, 1100}[tier];
        p.camY = 90;
        p.rc = 15;
        p.vmax = 67;
        p.baseY = 240;
        p.spin = 3.7;
        p.time = 14;
        return p;
    }

    @Test void solidStepsHaveAnInwardPathToTheThroatAcrossTiersAndSpins() {
        Scene s = new Scene();
        for (int tier = 0; tier < 3; tier++) for (int id = 0; id < 16; id++) {
            Params p = storm(tier, id);
            p.sense = id % 2 == 0 ? 1 : -1;
            p.spin += id;
            s.clear();
            FunnelGeometryE.build(p, s);
            assertTrue(s.total <= FunnelGeometryE.EST[tier]);
            var wall = s.layers[FunnelGeometry.WALL];
            double join = FunnelDeck.joinY(p);
            double drop = FunnelGeometryE.moundDrop(p, p.baseY - p.groundY);
            double r = FunnelGeometryE.moundRadius(p) * FunnelGeometryE.MOUND_SCALE[tier];
            double pitch = 2 * r / new int[]{19, 13, 8}[tier];
            double cos = Math.cos(FunnelDeck.rotation(p)), sin = Math.sin(FunnelDeck.rotation(p));
            // Undo the side taper and spin on horizontal bottom faces. Exclude
            // the translucent scud fringe, which is not part of the solid wall.
            boolean[][] solid = new boolean[41][41];
            for (int i = 0; i < 4 * wall.quads; i += 4) {
                if (wall.y[i] != wall.y[i + 2] || (wall.argb[i] >>> 24) < 200) continue;
                double scale = pitch * (1 + .42 * ((wall.y[i] + p.camY - join) / drop + .55));
                double x = .5 * (wall.x[i] + wall.x[i + 2]);
                double z = .5 * (wall.z[i] + wall.z[i + 2]) - p.cz;
                int a = (int) Math.round((x * cos + z * sin) / scale);
                int b = (int) Math.round((z * cos - x * sin) / scale);
                solid[20 + a][20 + b] = true;
            }
            assertTrue(solid[20][20]);
            for (int a = 0; a < 41; a++) for (int b = 0; b < 41; b++) {
                if (!solid[a][b] || (a == 20 && b == 20)) continue;
                assertTrue((a != 20 && solid[a + Integer.signum(20 - a)][b])
                        || (b != 20 && solid[a][b + Integer.signum(20 - b)]), "loose fold " + id);
            }
        }
    }

    @Test void upperWispsStaySoftButDoNotDisappear() {
        Scene s = new Scene();
        for (int tier = 0; tier < 3; tier++) {
            int n = 0, visible = 0;
            for (int id = 0; id < 16; id++) {
                Params p = storm(tier, id);
                p.spin += id;
                p.camZ = p.cz; // Resolve the entire ring from inside the column.
                s.clear();
                FunnelGeometryE.build(p, s);
                var w = s.layers[FunnelGeometryE.WISP];
                double neck = FunnelDeck.joinY(p) - .48 * FunnelGeometryE.moundDrop(p, p.baseY - p.groundY);
                for (int i = 0; i < 4 * w.quads; i++) {
                    double h = (w.y[i] + p.camY - p.groundY) / (neck - p.groundY);
                    if (h < .61 || h > .76) continue;
                    // Measure across the ring, independent of the centre-line bend.
                    double limit = 2 * 1.08 * FunnelGeometryE.rvis(p, h);
                    for (int j = 0; j < i; j++) if (w.y[i] == w.y[j]) {
                        assertTrue(Math.hypot(w.x[i] - w.x[j], w.z[i] - w.z[j]) < limit);
                    }
                    int alpha = w.argb[i] >>> 24;
                    assertTrue(alpha <= 130);
                    if (alpha > 25) visible++;
                    n++;
                }
            }
            assertTrue(n > 0 && visible > .25 * n, tier + " visible " + visible + "/" + n);
        }
    }
}