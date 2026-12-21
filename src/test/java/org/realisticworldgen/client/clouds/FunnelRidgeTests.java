package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.FunnelGeometry.Mesh;
import org.realisticworldgen.client.clouds.FunnelGeometry.Params;
import org.realisticworldgen.client.clouds.FunnelGeometry.Scene;

import static org.junit.jupiter.api.Assertions.*;

class FunnelRidgeTests {
    private record Profile(double tip, double neck, double rim) {}

    private static double highest(Mesh mesh) {
        double top = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 4 * mesh.quads; i++) top = Math.max(top, mesh.y[i]);
        return top;
    }

    private static Profile crossing(int ground, double deck, boolean voxel) {
        var p = new Params();
        p.id = 847;
        p.cz = 144;
        p.camY = 187;
        p.vmax = 67;
        p.rc = 32;
        p.spin = 3;
        var axis = FunnelFoot.resolve(0, p.camY, 0, 0, p.cz, p.rc, 192, ground,
                (x, z) -> fail("loaded axis should not search for an edge"));
        FunnelGeometryE.fillShape(p, axis.footY(), axis.groundY(), 204, deck, axis.src());
        assertEquals(ground + FunnelGeometryE.VISUAL_BASE_MIN, p.baseY);
        var s = new Scene();
        if (voxel) FunnelGeometryE.build(p, s);
        else FunnelGeometry.build(p, s);
        Mesh body = s.layers[FunnelGeometry.BAND], wall = s.layers[FunnelGeometry.WALL];
        assertTrue(body.quads > 0 && wall.quads > 0);
        double low = Double.POSITIVE_INFINITY;
        for (int i = 0; i < 4 * body.quads; i++) low = Math.min(low, body.y[i]);
        return new Profile(low + p.camY, highest(body) + p.camY, highest(wall) + p.camY);
    }

    @Test void oneBlockAcrossTheParentBaseMovesBothEndsByOneBlock() {
        for (boolean voxel : new boolean[]{true, false}) {
            for (double deck : new double[]{Double.NaN, 264, 350}) {
                var before = crossing(203, deck, voxel);
                assertEquals(203, before.tip());
                for (int y : new int[]{204, 205, 269, 300}) {
                    var profile = crossing(y, deck, voxel);
                    assertEquals(y, profile.tip());
                    assertEquals(y - 203, profile.neck() - before.neck(), 1e-4);
                    assertEquals(y - 203, profile.rim() - before.rim(), 1e-4);
                }
            }
        }
    }

    @Test void unknownBasesAndUnloadedTerrainRetainTheirFallback() {
        var p = new Params();
        for (double missing : new double[]{Double.NaN, Double.POSITIVE_INFINITY, -64, 0}) {
            FunnelGeometryE.fillShape(p, 216, 216, missing, Double.NaN, 0);
            assertEquals(336, p.baseY);
        }
        for (int source : new int[]{1, 2, 3}) {
            double foot = source == 1 ? 115 : 216;
            FunnelGeometryE.fillShape(p, foot, 216, 204, Double.NaN, source);
            assertEquals(foot, p.groundY);
            assertEquals(216, p.shapeGroundY);
            assertEquals(336, p.baseY);
        }
        FunnelGeometryE.fillShape(p, 216, 216, 345, 287, 0);
        assertEquals(287 - FunnelDeck.INTO_DECK, p.baseY);
    }
}
