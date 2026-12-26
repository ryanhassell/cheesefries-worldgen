package org.realisticworldgen.client.clouds;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.FunnelGeometry.Params;
import org.realisticworldgen.client.clouds.FunnelGeometry.Scene;
import org.realisticworldgen.client.clouds.gpu.CloudWorker;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DistantFunnelTests {
    // Window 12345, MEDIUM, step 6328. Coordinates retain the decoded float precision.
    private static final CloudCell CELL = new CloudCell(1639679184L, CloudCell.KIND_SUPERCELL, 1,
            -8051.9912109375, -11013.79296875, 1.2, 0, 1069, .47, 28.5, .00046, 6.25,
            256.32, 673.75, 673.75, 636.65, 673.75, 2149.842041015625, 1, 0);

    private static Params axis() {
        var p = new Params();
        p.cx = -8327.060546875;
        p.cz = -10702.6669921875;
        p.vx = 1.25;
        p.groundY = 128;
        p.baseY = 257.75;
        p.camY = 129.62;
        p.rc = 20;
        p.vmax = 36;
        return p;
    }

    private static double at(Params p, double x, double z, double end) {
        p.camX = x;
        p.camZ = z;
        double d = Math.hypot(p.cx - x, p.cz - z);
        p.tier = FunnelGeometryE.tierOf(d);
        return FunnelDeck.distantCoverage(p, d, end, List.of(CELL));
    }

    @Test void recordedApproachKeepsTheActualHazardEvenWithShortCloudDistance() {
        var p = axis();
        assertEquals(0, at(p, -14336, -11264, 2048));
        assertEquals(0, at(p, -12250, -11069, 2048));
        for (double end : new double[]{32, 512, 1024, 2048}) {
            assertEquals(1, at(p, -9590, -10823, end));
            assertEquals(1, at(p, p.cx - 3000, p.cz, end));
            assertTrue(at(p, p.cx - 3001, p.cz, end) > .9999);
        }
        // The downshear anvil still reaches the camera, well beyond 3 km.
        assertEquals(1, at(p, CELL.x() + 3800, CELL.z(), 2048));
        assertEquals(0, at(p, -14336, -11264, 2048));
        assertEquals(1, at(p, -14336, -11264, 0));
    }

    @Test void missingUnrelatedAndAmbiguousParentsFailOpen() {
        var p = axis();
        assertEquals(1, FunnelDeck.distantCoverage(p, 6000, 2048, List.of()));
        assertEquals(1, FunnelDeck.distantCoverage(p, 6000, 2048, List.of(CELL, CELL)));
        for (int kind : new int[]{FunnelGeometry.KIND_BAND, FunnelGeometry.KIND_WATERSPOUT,
                FunnelGeometry.KIND_LANDSPOUT}) {
            p.kind = kind;
            assertEquals(1, at(p, -14336, -11264, 2048));
        }
        p = axis();
        p.vz = 2;
        assertEquals(1, at(p, -14336, -11264, 2048));
        p.vz = 0;
        p.cz += 2000;
        assertEquals(1, at(p, -14336, -11264, 2048));
    }

    @Test void continuousAcrossMotionAndSliderChanges() {
        var p = axis();
        double last = 1;
        for (int x = -9590; x >= -14336; x--) {
            double now = at(p, x, -10823, 2048);
            assertTrue(now <= last && last - now < .004);
            last = now;
        }
        assertEquals(0, last);
        double previous = CloudDistanceFade.fadeEnd();
        try {
            CloudDistanceFade.set(2048);
            last = at(p, -11700, -11069, 2048);
            for (int i = 0; i < 400; i++) {
                CloudDistanceFade.advanceCloudDistance(2, 100_000_000);
                double now = at(p, -11700, -11069, CloudDistanceFade.fadeEnd());
                assertTrue(now <= last && last - now < .094);
                last = now;
            }
            assertTrue(last < .6);
        } finally {
            CloudDistanceFade.set(previous);
        }
    }

    @Test void horizontalSupportAgreesWithTheRealPlanner() throws Exception {
        var gate = CloudWorker.class.getDeclaredMethod("outsideFade", CloudCell.class,
                double.class, double.class, double.class);
        gate.setAccessible(true);
        double previous = CloudDistanceFade.fadeEnd();
        try {
            for (int end : new int[]{32, 512, 1024, 2048}) {
                CloudDistanceFade.set(end);
                for (int i = 0; i < 32; i++) {
                    double angle = i * Math.PI / 16;
                    for (int r = 2000; r < 7000; r += 37) {
                        double dx = r * Math.cos(angle), dz = r * Math.sin(angle);
                        double nearest = FunnelDeck.nearest(CELL, CELL.x() - dx, CELL.z() - dz);
                        assertEquals((boolean) gate.invoke(null, CELL, dx, dz, Math.hypot(dx, dz)), nearest >= end);
                    }
                }
            }
        } finally {
            CloudDistanceFade.set(previous);
        }
    }

    @Test void softProxySurvivesCutoutAndDoesNotRedirectAnotherTornado() {
        var p = axis();
        var scene = new Scene();
        var wall = scene.layers[FunnelGeometry.WALL];
        var wisp = scene.layers[FunnelGeometryE.WISP];
        p.alpha = at(p, -9590, -10823, 2048);
        FunnelGeometryE.build(p, scene, false);
        int solid = wall.quads, soft = wisp.quads;
        assertTrue(solid > 0);
        p.alpha = at(p, -12125, -11069, 2048);
        assertTrue(p.alpha > .01 && p.alpha < .35);
        FunnelGeometryE.build(p, scene, true);
        assertSame(wall, scene.layers[FunnelGeometry.WALL]);
        assertEquals(solid, wall.quads);
        assertTrue(wisp.quads > soft);
        assertTrue((wisp.argb[4 * soft] >>> 24) < 90);
        assertFalse(FunnelDeck.writesDepth(FunnelGeometryE.WISP));
        assertTrue(FunnelDeck.writesDepth(FunnelGeometry.WALL));
        int total = scene.total;
        p.alpha = at(p, -14336, -11264, 2048);
        FunnelGeometryE.build(p, scene, true);
        assertEquals(total, scene.total);
        p.alpha = at(p, -9590, -10823, 2048);
        FunnelGeometryE.build(p, scene, false);
        assertEquals(2 * solid, wall.quads);
        assertTrue(scene.total <= FunnelGeometry.MAX_QUADS);
    }
}
