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
}