package org.realisticworldgen.client.clouds.style.c;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.VortexFeed;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.FunnelGeometry;
import org.realisticworldgen.planet.atmosphere.CellView;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;
import static org.junit.jupiter.api.Assertions.*;

class SoftSevereStormTests {
    final float[] rows = SoftStormPack.newStormTexture(), bubbles = SoftFieldPack.newBubbleTexture();
    final SoftMarchReference.Frame frame = new SoftMarchReference.Frame();
    final SoftMarchReference.Camera camera = new SoftMarchReference.Camera();
    final SoftMarchReference ref = new SoftMarchReference(new SoftMarchReference.Fields(
            SoftFieldPack.newLayerMap(), SoftCloudRecords.newGrid(0, 0, 256, 1),
            bubbles, rows, null), frame, camera, 1, 1);
    static final int DROP = SoftStormPack.T_TIER * 4 + 2;

    static CloudCell cell(int kind, int stage, double age, double x, int wind) {
        var h = new CloudGeometry.CellHeights();
        CloudGeometry.cellColumn(63, 42, 370, stage, age, 35, h);
        return new CloudCell(17, kind, stage, x, 0, wind * 8, 0, 1200, age, 35, .02, 8,
                h.baseY, h.topY, h.elY, h.anvilBaseY, h.anvilTopY, 1200 * h.anvilSpread, wind, 0);
    }

    void pack(CloudCell c, double origin) {
        frame.game = true;
        var result = StyleCScene.packStorms(List.of(c), 0, 0, c.x(), 0, origin, 0, 63, null, bubbles, rows);
        assertEquals(1, result.written());
    }

    @Test void actualGrowthAndShearControlTheSilhouette() {
        var young = cell(CloudCell.KIND_THUNDER, 0, .04, 0, 1);
        pack(young, 0);
        assertEquals(young.topY(), rows[4], .001);
        assertTrue(rows[4] < young.elY() - 100);
        assertEquals(0, ref.stormDensity(0, young.topY() + 32, 0, 4));
        assertEquals(0, ref.stormAnvil(0, 0, 0, young.topY(), 0, 4));
        for (int direction : new int[]{1, -1}) {
            var mature = cell(CloudCell.KIND_SUPERCELL, 1, .51, 0, direction);
            pack(mature, 0);
            double ice = (rows[5] + rows[4] - rows[7]) / 2;
            assertTrue(rows[4] - rows[7] - rows[5] > 20);
            assertTrue(ref.stormAnvil(0, 0, direction * 800, ice, 0, 4) > .15);
            assertEquals(0, ref.stormAnvil(0, 0, -direction * 800, ice, 0, 4));
            int last = 4;
            while (last + 11 < 512 && bubbles[last + 11] > 0) last += 8;
            assertTrue(direction * bubbles[last] > 60);
            assertEquals(0, rows[DROP]);
        }
    }

    static VortexFeed.Item axis(double origin) {
        var a = new VortexFeed.Item();
        a.alpha = a.reach = 1;
        a.groundY = 63;
        a.baseY = 207;
        a.rc = 26;
        a.vmax = 60;
        a.kind = FunnelGeometry.KIND_TORNADO;
        a.stage = FunnelGeometry.MATURE;
        a.prevAx = origin - 301;
        a.ax = origin - 299;
        a.prevAz = a.az = 360;
        return a;
    }

    @Test void wallFollowsVisibleAxisAtRealRearFlankOffsetAndCannotBeSkipped() {
        for (double offset : new double[]{0, 65536, -65536}) {
            pack(cell(CloudCell.KIND_SUPERCELL, 1, .5, offset, 1), offset);
            double y = rows[2] - 8;
            assertEquals(0, ref.stormDensity(-300, y, 360, 4));
            SoftStormPack.walls(rows, 1, List.of(axis(offset)), .5, offset, 0, true);
            assertEquals(-300, rows[14]);
            assertEquals(360, rows[15]);
            assertTrue(ref.stormDensity(-300, y, 360, 4) > .6);
            assertEquals(0, ref.stormDensity(300, y, -360, 4));
            assertEquals(0, ref.stormDensity(-300, rows[2] - 49, 360, 4));
            camera.x = -300;
            camera.y = y;
            camera.z = -700;
            var env = ref.stormEnvelope(0, 0, 1);
            assertTrue(env[0] <= 1060 && env[1] >= 1060);
            for (int i = 0; i <= 32; i++) {
                double u = i / 32.0;
                double x = -300 * u, z = 360 * u, h = rows[2] + (1 - u) * 9;
                assertTrue(ref.stormDensity(x, h, z, 4) > .3);
                assertTrue(ref.stormGap(x, h, z, 4) <= 0);
            }
        }
    }

    @Test void noWallsForFadedDistantOrUnrelatedWeatherAndNoStaleRows() {
        for (int kind : new int[]{CloudCell.KIND_THUNDER, CloudCell.KIND_SHOWER, CellView.KIND_TC_TOWER}) {
            pack(cell(kind, 1, .5, 0, 1), 0);
            SoftStormPack.walls(rows, 1, List.of(axis(0)), .5, 0, 0, false);
            assertEquals(0, rows[DROP]);
        }
        pack(cell(CloudCell.KIND_SUPERCELL, 1, .5, 0, 1), 0);
        var axis = axis(0);
        axis.alpha = 0;
        SoftStormPack.walls(rows, 1, List.of(axis, axis(1800)), .5, 0, 0, true);
        assertEquals(0, rows[DROP]);
        axis.alpha = 1;
        axis.kind = FunnelGeometry.KIND_LANDSPOUT;
        SoftStormPack.walls(rows, 1, List.of(axis), .5, 0, 0, true);
        assertEquals(0, rows[DROP]);
        SoftStormPack.walls(rows, 1, List.of(axis(0)), .5, 0, 0, false);
        assertTrue(rows[DROP] > 0);
        pack(cell(CloudCell.KIND_SUPERCELL, 1, .5, 0, 1), 0);
        assertEquals(0, rows[DROP]);
    }
}
