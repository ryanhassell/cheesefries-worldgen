package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.FunnelGeometry.Mesh;
import org.realisticworldgen.client.clouds.FunnelGeometry.Params;
import org.realisticworldgen.client.clouds.FunnelGeometry.Scene;

import static org.junit.jupiter.api.Assertions.*;

class FunnelCollarTests {
    private static Params storm(int tier, double radius) {
        Params p = new Params();
        p.tier = tier;
        p.id = 416467885;
        p.cz = new int[]{320, 425, 1100}[tier];
        p.camY = 142;
        p.groundY = 64;
        p.baseY = 246;
        p.rc = radius;
        p.vmax = 67;
        p.spin = 3.9;
        return p;
    }

    @Test void edgeTucksIntoTheParentWhileDeepFoldsStillReachTheThroat() {
        Scene scene = new Scene();
        for (int tier = 0; tier < 3; tier++) for (int radius : new int[]{9, 15, 27}) {
            Params p = storm(tier, radius);
            double drop = FunnelGeometryE.moundDrop(p, p.baseY - p.groundY);
            double join = FunnelDeck.joinY(p);
            scene.clear();
            FunnelGeometryE.build(p, scene);
            Mesh wall = scene.layers[FunnelGeometry.WALL];
            int shallow = 0, deep = 0, solid = 0;
            for (int i = 0; i < wall.quads * 4; i += 4) {
                // Camera below the wall. Exclude side strips and translucent scud.
                if (wall.y[i] != wall.y[i + 2] || (wall.argb[i] >>> 24) < 200) continue;
                double depth = join - (wall.y[i] + p.camY);
                if (depth < .10 * drop) shallow++;
                if (depth > .50 * drop) deep++;
                solid++;
            }
            assertTrue(shallow > solid / 4, tier + " tucked " + shallow + "/" + solid);
            assertTrue(deep > 0);
            assertTrue(scene.total <= FunnelGeometryE.EST[tier]);
        }
    }

    private static Mesh wall(Params p, int tint) {
        p.cloudRgb = tint;
        Scene scene = new Scene();
        FunnelGeometryE.build(p, scene);
        return scene.layers[FunnelGeometry.WALL];
    }

    @Test void dimParentsRetainTheirTintAtTheJoinWithoutChangingDepthOrCoverage() {
        Params p = storm(1, 15);
        p.night = 5. / 11;
        for (int c = 0; c < 3; c++) {
            p.lt[c + 3] = .44;
            p.lt[c + 6] = .04;
        }
        // Both samples are below the ordinary visibility floor.
        Mesh dim = wall(p, 0x525265);
        Mesh lit = wall(p, 0x808065);
        assertEquals(lit.quads, dim.quads);
        int shaded = 0;
        for (int i = 0; i < dim.quads * 4; i++) {
            assertEquals(lit.x[i], dim.x[i]);
            assertEquals(lit.y[i], dim.y[i]);
            assertEquals(lit.z[i], dim.z[i]);
            assertEquals(lit.argb[i] & 0xff0000ff, dim.argb[i] & 0xff0000ff);
            if ((dim.argb[i] & 0xff00) < (lit.argb[i] & 0xff00)) shaded++;
        }
        assertTrue(shaded > dim.quads);
    }
}