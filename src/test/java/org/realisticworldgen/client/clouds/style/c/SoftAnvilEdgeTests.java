package org.realisticworldgen.client.clouds.style.c;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudDistanceFade;
import org.realisticworldgen.client.clouds.gpu.CloudFrameValues;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SoftAnvilEdgeTests {
    private final double savedEnd = CloudDistanceFade.fadeEnd();
    private final float[] bubbles = SoftFieldPack.newBubbleTexture();
    private final float[] rows = SoftStormPack.newStormTexture();
    private int groundReads;

    @AfterEach void restoreDistance() {
        CloudDistanceFade.set(savedEnd);
    }

    private static CloudCell storm(int id, double radius, double x, double z, double ax, double az) {
        var h = new CloudGeometry.CellHeights();
        CloudGeometry.cellColumn(63, 42, 370, 1, .62, 35, h);
        return new CloudCell(id, CloudCell.KIND_SUPERCELL, 1, x, z, ax * 8, az * 8, radius, .62, 35, .02, 8,
                h.baseY, h.topY, h.elY, h.anvilBaseY, h.anvilTopY, radius * h.anvilSpread, ax, az);
    }

    private StyleCScene.Storms pack(List<CloudCell> cells, double x, double z, double tick) {
        return StyleCScene.packStorms(cells, 0, tick, x, 90, z, 0, 0, 63,
                (sx, sz) -> { groundReads++; return 63; }, bubbles, rows, null);
    }

    private double alpha(CloudCell storm, double gap, boolean bypassCull) {
        double end = CloudDistanceFade.fadeEnd(8);
        CloudDistanceFade.set(bypassCull ? 0 : end);
        double d = storm.anvilRadius() + end + gap;
        double ax = Math.cos(.125), az = Math.sin(.125);
        var camera = new SoftMarchReference.Camera();
        camera.x = ax * d;
        camera.y = 90;
        camera.z = az * d;
        var packed = pack(List.of(storm), camera.x, camera.z, 0);
        // One sightline up into the fringe. The actual march keeps the same fade even in the control.
        camera.invViewProj[12] = -.42 * ax;
        camera.invViewProj[13] = .913;
        camera.invViewProj[14] = -.42 * az;
        camera.invViewProj[15] = 1;
        var v = new CloudFrameValues();
        v.fadeEnd = (float) end;
        v.cameraY = (float) camera.y;
        var quality = new StyleCScene.Quality(StyleCBudget.CAP_MEDIUM, true, false, SoftMarchReference.NOISE_ANALYTIC);
        var frame = StyleCScene.frame(v, 6000, 0, null, packed, quality, 1, 0, 0, 0, 0);
        var fields = new SoftMarchReference.Fields(SoftFieldPack.newLayerMap(),
                SoftCloudRecords.newGrid(0, 0, 256, 1), bubbles, rows, null);
        return new SoftMarchReference(fields, frame, camera, 1, 1).pixel(0, 0).alpha;
    }

    @Test void cameraCrossesNominalReachWithoutLosingOpaqueIce() {
        var cell = storm(17, 1200, 0, 0, 1, 0);
        double before = alpha(cell, -.01, false);
        double expected = alpha(cell, .01, true);
        assertTrue(expected > .8);
        assertEquals(before, expected, .005);
        assertEquals(expected, alpha(cell, .01, false), 1e-8);
    }

    @Test void movingFlankUsesAdvancedCentreAndDirectionBeforeGroundReads() {
        CloudDistanceFade.set(256);
        for (int sign : new int[]{1, -1}) {
            var toward = storm(17, 1200, 0, -4000 * sign, 0, sign);
            assertEquals(0, pack(List.of(toward), 0, 0, 0).written());
            assertEquals(0, pack(List.of(storm(18, 1200, 0, -3300 * sign, 0, -sign)), 0, 0, 0).written());
            assertEquals(0, pack(List.of(storm(19, 1200, 0, -3300 * sign, 1, 0)), 0, 0, 0).written());
            assertEquals(1, pack(List.of(toward), 0, 0, 1750).written());
            assertEquals(-3300 * sign, rows[1]);
        }
        assertEquals(2, groundReads);
    }

    @Test void fringeDoesNotEvictDirectHitsEvenWhenCloser() {
        CloudDistanceFade.set(256);
        var cells = new ArrayList<CloudCell>();
        for (int i = 0; i < SoftFieldPack.BUBBLE_SLOTS; i++) cells.add(storm(i, 1800, -4000 - i, 0, 1, 0));
        pack(cells, 0, 0, 0);
        float[] original = rows.clone();
        cells.add(storm(200, 1200, -3300, 0, 1, 0));
        var result = pack(cells, 0, 0, 0);
        assertEquals(SoftFieldPack.BUBBLE_SLOTS, result.written());
        assertEquals(1, result.overSlots());
        assertArrayEquals(original, rows);
        assertEquals(2 * SoftFieldPack.BUBBLE_SLOTS, groundReads);
    }
}
