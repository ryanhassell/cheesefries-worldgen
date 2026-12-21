package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.FunnelGeometry.Mesh;
import org.realisticworldgen.client.clouds.FunnelGeometry.Params;
import org.realisticworldgen.client.clouds.FunnelGeometry.Scene;

import static org.junit.jupiter.api.Assertions.*;

class FunnelBendTests {
    private static Params storm(int tier) {
        Params p = new Params();
        p.cz = new double[]{360, 680, 1150}[tier];
        p.tier = tier;
        p.camX = .055 * p.cz; // Keep the camera off the facet culling threshold.
        p.camY = 72;
        p.baseY = 214;
        p.id = 847;
        p.time = 41.5;
        p.spin = 1.3;
        p.rc = 38;
        p.vmax = 67;
        return p;
    }

    private static Scene draw(Params p, double speed) {
        p.vz = speed;
        var scene = new Scene();
        FunnelGeometryE.build(p, scene);
        assertTrue(scene.total < FunnelGeometryE.EST[p.tier]);
        return scene;
    }

    // Hold the heading along Z so the existing forward lean changes only Z.
    // A nearly stationary reference keeps all the same eddies and rotation.
    private static double displacement(Params p, int layer, double speed) {
        Mesh still = draw(p, .0001).layers[layer];
        Mesh moving = draw(p, speed).layers[layer];
        assertTrue(still.quads > 0);
        assertEquals(still.quads, moving.quads);
        double peak = 0;
        double height = p.baseY - p.groundY;
        for (int i = 0; i < 4 * moving.quads; i++) {
            assertEquals(still.y[i], moving.y[i]);
            double dx = moving.x[i] - still.x[i];
            double y = moving.y[i] + p.camY - p.groundY;
            if (y <= 0 || y >= .36 * height) assertEquals(0, dx, 1e-5);
            assertTrue(Math.abs(dx) <= .04 * height);
            if (Math.abs(dx) > Math.abs(peak)) peak = dx;
        }
        return peak;
    }

    @Test void movingLowerColumnTurnsWithRotationAcrossDetailLevels() {
        for (int tier = 0; tier <= 2; tier++) {
            Params p = storm(tier);
            double bend = displacement(p, FunnelGeometry.BAND, 5);
            assertTrue(bend < -1.5);
            assertTrue(Math.abs(displacement(p, FunnelGeometry.BAND, .01)) < .03);
            if (tier < 2) assertEquals(bend, displacement(p, FunnelGeometryE.CORE, 5), 1e-4);
            p.sense = -1;
            // Pixel minimums at the distant tier depend on the moved ring's distance.
            assertEquals(-bend, displacement(p, FunnelGeometry.BAND, 5), .005);
        }
    }

    @Test void ropeAndSpoutsKeepTheirOwnShape() {
        Params p = storm(0);
        p.stage = FunnelGeometry.ROPE_STAGE;
        assertEquals(0, displacement(p, FunnelGeometry.ROPE, 5), 1e-5);
        p.stage = FunnelGeometry.MATURE;
        p.kind = FunnelGeometry.KIND_LANDSPOUT;
        assertEquals(0, displacement(p, FunnelGeometry.ROPE, 5), 1e-5);
        p.kind = FunnelGeometry.KIND_WATERSPOUT;
        assertEquals(0, displacement(p, FunnelGeometry.BAND, 5), 1e-5);
    }
}
