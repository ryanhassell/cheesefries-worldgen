package org.realisticworldgen.client.clouds.style.a;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.StormVolume;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import static org.junit.jupiter.api.Assertions.*;

class StormContourTests {
    private static StyleAEnvelope.Storm mesh(CloudCell cell, int level) {
        StormVolume volume = StormVolume.ofAt(cell, 0, 0);
        return (StyleAEnvelope.Storm) StyleAEnvelope.storm(volume, 63, level - 1,
                SupercellProfile.of(cell, volume, 63), false);
    }

    @Test void shallowParentBreaksUpTheLongFlatFlankWithoutOpeningItsCentre() {
        // Quantized tornado parent, seed 847, 560 ticks after formation.
        var parent = new CloudCell(2303374185L, CloudCell.KIND_SUPERCELL, CloudGeometry.STAGE_MATURE,
                -148.61, 181.71, 3.4, 1, 877, .34039, 13.26, .00008759, 1.35,
                225.33, 288.15, 288.15, 260.19, 288.15, 518.95, .959365, .282166);
        int[] footprint = {2450, 613, 150};
        for (int level = 0; level <= 2; level++) {
            var m = mesh(parent, level);
            int longest = 0, coverage = 0;
            for (int k = m.gridK0(); k < m.gridK0() + m.gridNk(); k++) {
                int run = 0, previous = -1;
                for (int i = m.gridI0(); i < m.gridI0() + m.gridNi(); i++) {
                    int[] spans = m.spans(i, k);
                    int lo = spans.length == 0 ? -1 : spans[0];
                    run = lo < 0 ? 0 : lo == previous ? run + 1 : 1;
                    previous = lo;
                    longest = Math.max(longest, run);
                    if (lo >= 0) {
                        coverage++;
                        assertTrue(joins(spans, m.spans(i - 1, k)) || joins(spans, m.spans(i + 1, k))
                                || joins(spans, m.spans(i, k - 1)) || joins(spans, m.spans(i, k + 1)),
                                "isolated column at " + i + ", " + k);
                    }
                    if (Math.hypot(i + .5, k + .5) * m.cellSize() < .1 * parent.r()) {
                        assertTrue(lo >= 0);
                        assertEquals(m.drawnBaseY(), m.originY() + lo * m.layerSize(), 1e-7);
                    }
                }
            }
            if (level < 2) assertTrue(longest * m.cellSize() < .55 * parent.r(), "flat run " + longest * m.cellSize());
            assertEquals(footprint[level], coverage, "changed the storm footprint");
        }
    }

    private static boolean joins(int[] span, int[] other) {
        for (int k = 0; k < other.length; k += 2) {
            if (span[0] < other[k + 1] && span[1] > other[k]) return true;
        }
        return false;
    }

    @Test void wetWallAndTailStayBelowTheUnchangedStretchPivot() {
        var cell = new CloudCell(439209428, CloudCell.KIND_SUPERCELL, CloudGeometry.STAGE_MATURE,
                -301.5, 312.5, 1.55, .41, 1050, .48, 28, .002, 6, 258, 518, 530, 483, 518, 1470, .966, .259);
        var s = StormVolume.ofAt(cell, 0, 0);
        var profile = SupercellProfile.of(cell, s, 63);
        for (int level = 0; level <= 2; level++) {
            var m = mesh(cell, level);
            int checked = 0;
            for (int i = -40; i <= 40; i++) for (int k = -40; k <= 40; k++) {
                double drop = profile.drop((i + .5) * m.cellSize(), (k + .5) * m.cellSize());
                if (drop <= m.layerSize()) continue;
                int[] spans = m.spans(i, k);
                assertTrue(spans.length >= 2);
                assertTrue(m.originY() + spans[0] * m.layerSize() <= cell.baseY() - drop + 1e-7);
                assertTrue(m.originY() + spans[1] * m.layerSize() > m.drawnBaseY());
                checked++;
            }
            assertTrue(checked > 5);
        }
    }

    private static CloudCell parent(double vx, double vz, double rain) {
        // Recorded 6328_nearer parent in storm-local space, with its anvil along +X.
        return new CloudCell(1639679184L, CloudCell.KIND_SUPERCELL, CloudGeometry.STAGE_MATURE,
                0, 0, vx, vz, 1069, .470588237, 28.5, rain, 6.25, 256.3193664550781,
                673.75, 673.75, 636.6499633789062, 673.75, 2149.842041015625, 1, 0);
    }

    private static boolean covered(StyleAEnvelope.Storm m, double x, double y, double z) {
        int[] spans = m.spans((int) Math.floor(x / m.cellSize()), (int) Math.floor(z / m.cellSize()));
        double layer = (y - m.originY()) / m.layerSize();
        for (int i = 0; i < spans.length; i += 2) {
            if (layer >= spans[i] && layer < spans[i + 1]) return true;
        }
        return false;
    }

    @Test void recordedWetFlankMeetsTheWallAtTheMovingJoin() {
        var c = parent(1.2, 0, .00045754696475341916);
        for (int level = 0; level <= 2; level++) {
            var m = mesh(c, level);
            // Axis relative to the cell at touchdown. Include the previous mesh 80 ticks behind.
            for (double dx : new double[]{-275.07, -279.87}) {
                assertTrue(covered(m, dx, 263, 311.13), "missing join at LOD " + level);
            }
            // Check the column path back to the tower, not just an isolated rim voxel.
            for (int i = 0; i <= 64; i++) {
                double t = i / 64.0;
                assertTrue(covered(m, -275.07 * t, 281, 311.13 * t), "broken feeder at " + i);
            }
            assertFalse(covered(m, -275, 281, 470), "crosswind extent escaped the shaft flank");
        }
    }

    @Test void aWetFeederRotatesWithTheShaftButNotIntoStillOrDryAir() {
        double rate = .00045754696475341916;
        var north = mesh(parent(0, -1.2, rate), 1);
        assertTrue(covered(north, 311, 281, 275));
        assertTrue(covered(north, -311, 281, 275));
        assertFalse(covered(mesh(parent(1.2, 0, 0), 1), -275, 281, 311));
        assertFalse(covered(mesh(parent(0, 0, rate), 1), -275, 281, 311));
    }

    @Test void terrainAboveTheSupercellBaseCannotLiftOffIndividualFlankCubes() {
        var ridge = new CloudCell(4283540686L, CloudCell.KIND_SUPERCELL, CloudGeometry.STAGE_MATURE,
                0, 0, 1.2f, .2f, 1370, .36078432f, 26.55f, .00045754696475341916, 5.625,
                157.25729370117188, 561.1282348632812, 561.1282348632812, 525.1982421875,
                561.1282348632812, 1098.8555908203125, .986393928527832, .16439898312091827);
        var storm = parent(1.2f, 0, .00045754696475341916);
        for (var c : new CloudCell[]{ridge, storm}) {
            StormVolume v = StormVolume.ofAt(c, 0, 0);
            var level = StyleAEnvelope.storm(v, c.baseY(), 0, SupercellProfile.of(c, v, c.baseY()), false);
            for (double ground : c == ridge ? new double[]{159, 220} : new double[]{279, 317}) {
                var high = StyleAEnvelope.storm(v, ground, 0, SupercellProfile.of(c, v, ground), false);
                assertEquals(level.originY(), high.originY());
                for (int k = high.gridK0(); k < high.gridK0() + high.gridNk(); k++) {
                    for (int i = high.gridI0(); i < high.gridI0() + high.gridNi(); i++) {
                        int[] col = high.spans(i, k);
                        assertArrayEquals(level.spans(i, k), col);
                        if (col.length > 0 && col[1] == col[0] + 1) {
                            assertTrue(joins(col, high.spans(i - 1, k)) || joins(col, high.spans(i + 1, k))
                                    || joins(col, high.spans(i, k - 1)) || joins(col, high.spans(i, k + 1)));
                        }
                    }
                }
            }
        }
    }
}
