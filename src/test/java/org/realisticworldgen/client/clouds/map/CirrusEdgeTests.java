package org.realisticworldgen.client.clouds.map;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudSource;

import static org.junit.jupiter.api.Assertions.*;

class CirrusEdgeTests {
    private static final int HIGH = CloudSource.GROUP_HIGH;

    @Test void brokenHighCloudKeepsFilamentsWithoutDominantStraightEdges() {
        CloudMap map = new CloudMap(319, 0, 0);
        map.recentre(HIGH, 0, 0);
        for (int tx = -2; tx < 2; tx++) {
            for (int tz = -2; tz < 2; tz++) {
                MapRules.pass(map, HIGH, 0, tx, tz, 100, (group, level, x, z, s) -> {
                    s.sculpted = true;
                    s.cover = .5;
                    s.baseY = 350;
                    s.topY = 365;
                    return true;
                });
            }
        }
        // Track oriented boundaries across tile joins, not the lengths of the wisps.
        int half = CloudMap.tileCells(0) / 2;
        int on = 0, along = 0, across = 0, straight = 0;
        for (int z = -4 * half; z < 4 * half - 1; z++) {
            int last = 0, run = 0;
            for (int x = -4 * half; x < 4 * half; x++) {
                int cell = occupied(map, x, z);
                on += cell;
                if (x > -4 * half && cell != occupied(map, x - 1, z)) along++;
                int edge = cell - occupied(map, x, z + 1);
                if (edge != 0) across++;
                if (edge != last) {
                    if (run >= half) straight += run;
                    run = 0;
                    last = edge;
                }
                if (edge != 0) run++;
            }
            if (run >= half) straight += run;
        }
        int cells = 8 * half * (8 * half - 1);
        assertTrue(on > cells * .35 && on < cells * .65);
        assertTrue(across > 4 * along, "high cloud lost its long axis");
        assertTrue(straight * 10 < across, "half-tile straight edges " + straight + "/" + across);
    }

    private static int occupied(CloudMap map, int x, int z) {
        return MapLevels.isOn(map.wordAt(HIGH, 0, x, z)) ? 1 : 0;
    }

    @Test void shearRepeatsAtBothNonIntegralLatticePeriods() {
        for (int x = -5000; x <= 5000; x += 47) {
            double z = -x * .25 - 121;
            double a = CloudForms.threshold(75, HIGH, x, z, 8192, 16384);
            assertEquals(a, CloudForms.threshold(75, HIGH, x - 8192, z, 8192, 16384), 1e-10);
            assertEquals(a, CloudForms.threshold(75, HIGH, x, z + 16384, 8192, 16384), 1e-10);
        }
    }
}
