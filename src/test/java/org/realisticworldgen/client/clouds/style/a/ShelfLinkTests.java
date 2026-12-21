package org.realisticworldgen.client.clouds.style.a;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.StormVolume;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import static org.junit.jupiter.api.Assertions.*;

class ShelfLinkTests {
    private static CloudCell cell(int id, int radius, double rain, double vx, double vz) {
        return new CloudCell(id, CloudCell.KIND_SUPERCELL, CloudGeometry.STAGE_MATURE, 0, 0,
                vx, vz, radius, .48, 28, rain, 6, 280, 555, 555, 518, 555, 2 * radius, 1, 0);
    }

    private static SupercellProfile profile(CloudCell c, double ground) {
        return SupercellProfile.of(c, StormVolume.of(c), ground);
    }

    @Test void shelfRotatesWithTheShaftAndFeedsIntoTheLowerWall() {
        for (int id = 1; id <= 16; id++) {
            var p = profile(cell(id, 700, .002, 18, 0), 63);
            var q = profile(cell(id, 700, .002, 0, 18), 63);
            double side = p.drop(0, 90) > 0 ? 1 : -1;
            double lip = p.drop(108, 0);
            assertTrue(lip > 20 && lip < p.drop(0, 90 * side));
            for (int i = 0; i <= 24; i++) {
                double x = 108 - i * 3, z = side * i * 3.75;
                double drop = p.drop(x, z);
                assertTrue(drop > 7, "broken join for storm " + id + " at " + i);
                assertEquals(drop, q.drop(-z, x), 1e-6);
            }
        }
    }

    @Test void dryAndHighMountainControlsKeepClearance() {
        var dry = profile(cell(51, 700, 0, 18, 0), 63);
        var wet = profile(cell(51, 700, .04, 18, 0), 63);
        var ridge = profile(cell(51, 700, .04, 18, 0), 232);
        assertEquals(0, dry.drop(108, 0));
        assertTrue(wet.drop(108, 0) > 0);
        assertEquals(0, ridge.drop(108, 0));
        for (int z = -160; z <= 160; z += 4) {
            for (int x = -320; x <= 180; x += 4) {
                double d = wet.drop(x, z);
                assertTrue(d >= 0 && d <= wet.maxDrop());
                if (x <= 0 || Math.hypot(x, z) >= .235 * 700) {
                    assertEquals(dry.drop(x, z), d);
                }
            }
        }
    }

    @Test void shelfAndWallShareAContinuousSpanThroughTheStretchPlane() {
        for (int radius : new int[]{500, 700, 1400}) {
            var c = cell(51, radius, .002, 18, 0);
            var profile = profile(c, 63);
            int side = profile.drop(0, .13 * radius) > 0 ? 1 : -1;
            for (int lod = 0; lod <= 1; lod++) {
                var env = (StyleAEnvelope.Storm) StyleAEnvelope.storm(StormVolume.of(c), 63, lod, profile, false);
                int pivot = (int) Math.round((env.drawnBaseY() - env.originY()) / env.layerSize());
                int i = (int) Math.floor(.15 * radius / env.cellSize());
                int start = i;
                int end = (int) Math.floor(.124 * radius / env.cellSize());
                for (int j = 0; j <= end; j++) {
                    int next = (int) Math.round(start * (1 - .6 * j / Math.max(1, end)));
                    for (int k = next; k <= i; k++) {
                        int[] span = env.spans(k, side > 0 ? j : -1 - j);
                        assertTrue(span.length >= 2 && span[0] < pivot && span[1] > pivot,
                                "gap at radius " + radius + ", lod " + lod + ", column " + k + "," + j);
                    }
                    i = next;
                }
            }
        }
    }
}
