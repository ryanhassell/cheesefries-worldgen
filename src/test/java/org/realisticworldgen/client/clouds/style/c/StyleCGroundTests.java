package org.realisticworldgen.client.clouds.style.c;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.GroundSnapshot;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StyleCGroundTests {
    @Test void movingOverACliffDoesNotLiftDistantColumns() {
        var terrain = new GroundSnapshot.Cache(1600).capture((x, z) -> {
            if (x == 0) return 260;
            if (x == -2) return 201;
            if (x == 6) return GroundSnapshot.ChunkHeights.MISSING;
            return 63;
        }, 0, 32, 16);
        for (double camera : new double[]{-.5, .5}) {
            var slices = new StyleCScene.SlicedCapture(new Deck(), camera, 350, 32, terrain, 0, 0);
            assertTrue(slices.step(Long.MAX_VALUE));
            var cap = slices.result();
            assertEquals(camera < 0 ? 63 : 260, cap.groundY);
            assertColumn(cap, 224, 32, 152);
            assertColumn(cap, -32, 32, 261);
            assertColumn(cap, 96, 32, 178);   // missing chunk uses the source's mean ground
            assertColumn(cap, 800, 32, 178);  // outside the snapshot
        }
    }

    @Test void aLaterSliceFollowsTheWindWithoutMovingItsTexel() {
        for (int first : new int[]{0, 8}) {
            var terrain = new GroundSnapshot.Cache().capture((x, z) -> x == 3 && z == -1 ? 260 : 63, 0, 0, 5);
            var source = new Deck();
            var slices = new StyleCScene.SlicedCapture(source, 0, 350, 0, terrain, first, 0);
            assertFalse(slices.step(0, first, 0));
            assertNull(slices.result());
            source.driftX = first + 20;
            source.driftZ = -40; // crosses a texel boundary
            assertTrue(slices.step(Long.MAX_VALUE, source.driftX, source.driftZ));
            assertEquals(52 + first, source.probeX);
            assertEquals(-8, source.probeZ);
            assertColumn(slices.result(), 32 + first, 32, 320);
        }
    }

    @Test void scalarCaptureStillUsesItsFixedGround() {
        var slices = new StyleCScene.SlicedCapture(new Deck(), 0, 350, 0, 260, 0, 0);
        assertTrue(slices.step(Long.MAX_VALUE));
        assertColumn(slices.result(), 224, 32, 320);
    }

    private static void assertColumn(StyleCScene.Capture cap, int x, int z, int expected) {
        int tx = SoftFieldPack.texelOf(cap.layerOriginX, x);
        int tz = SoftFieldPack.texelOf(cap.layerOriginZ, z);
        assertEquals(expected, SoftFieldPack.layerValue(cap.layers, SoftFieldPack.HALF_LOW, tx, tz, 0));
        assertEquals(expected + 80, SoftFieldPack.layerValue(cap.layers, SoftFieldPack.HALF_MID, tx, tz, 0));
        assertEquals(expected, cap.low[4 * (tz * SoftFieldPack.HALF_TEXELS + tx)]);
    }

    private static final class Deck implements CloudSource {
        double driftX, driftZ, probeX = Double.NaN, probeZ = Double.NaN;

        public long sourceId() { return 1; }
        public double tick() { return 1200; }
        public boolean ready() { return true; }
        public void cells(double x, double z, double radius, List<CloudCell> out) {}
        public void steeringWind(double x, double z, int group, double[] out) { out[0] = out[1] = 0; }
        public float rainIntensity(double x, double z) { return 0; }

        public void layers(double x, double z, double ground, LayerStack out) {
            if (x - driftX == 32 && z - driftZ == 32) {
                probeX = x;
                probeZ = z;
            }
            double local = Double.isFinite(ground) ? ground : 118;
            out.lowType = LayerStack.STRATUS;
            out.lowBaseY = (float) Math.max(152, local + CloudGeometry.CLEARANCE);
            out.lowTopY = out.lowBaseY + 40;
            out.midBaseY = out.lowBaseY + 80;
            out.midTopY = out.midBaseY + 40;
            out.lowCover = out.midCover = 1;
        }
    }
}
