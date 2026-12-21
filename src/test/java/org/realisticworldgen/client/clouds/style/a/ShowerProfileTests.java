package org.realisticworldgen.client.clouds.style.a;

import java.util.Arrays;
import java.util.HashSet;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.RainShaft;
import org.realisticworldgen.client.clouds.StormVolume;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import static org.junit.jupiter.api.Assertions.*;

class ShowerProfileTests {
    // Seed 847, step 78. The growing tower is 104 blocks tall, well short of its potential anvil.
    private static StyleAEnvelope.Storm shower(long id, double x, double z, double rain, int lod) {
        var s = StormVolume.of(new CloudCell(id, CloudCell.KIND_SHOWER, CloudGeometry.STAGE_TOWERING,
                x, z, 10, -5.4, 500, 1.0 / 255, 0, rain, 0, 171.25, 275.25, 515.34,
                495.34, 515.34, 0, .8799054, -.4751489));
        return new StyleAEnvelope.Storm(s, RainShaft.of(s, 63, 0), lod);
    }

    @Test void dryTowerRoundsOffAboveAndBelowWithoutAddingHeightOrADetachedShelf() {
        for (int lod : new int[]{0, 1}) {
            var storm = shower(439209428, 3282.714, 980.686, 0, lod);
            double size = storm.cellSize(), layer = storm.layerSize();
            var bottoms = new HashSet<Integer>();
            int highest = 0, cap = 0, occupied = 0;
            for (double x = 3000 + size / 2; x < 3600; x += size) {
                for (double z = 672 + size / 2; z < 1296; z += size) {
                    int[] span = storm.compute(x, z);
                    if (span.length == 0) continue;
                    assertEquals(2, span.length);
                    occupied++;
                    bottoms.add(span[0]);
                    double y = storm.originY() + span[0] * layer;
                    assertTrue(y >= storm.drawnBaseY() && y <= 171.25 + 16, "dry underside");
                    if (span[1] > highest) {
                        highest = span[1];
                        cap = 0;
                    }
                    if (span[1] == highest) cap++;
                }
            }
            assertEquals(275.25, storm.originY() + highest * layer, layer);
            assertTrue(bottoms.size() >= 3, "base must roll up at the rim");
            assertTrue(occupied > 80 && cap < .1 * occupied, "avoid one broad top tier");
        }
    }

    @Test void lobesMoveWithTheCellAndVaryById() {
        var a = shower(439209428, 0, 0, 0, 0);
        var b = shower(439209428, 8192, -4096, 0, 0);
        var c = shower(420, 0, 0, 0, 0);
        int different = 0;
        for (int x = -180; x <= 180; x += 12) {
            for (int z = -180; z <= 180; z += 12) {
                int[] span = a.compute(x, z);
                assertArrayEquals(span, b.compute(x + 8192, z - 4096));
                if (!Arrays.equals(span, c.compute(x, z))) different++;
            }
        }
        assertTrue(different > 50);
    }

    @Test void wetShaftStillMeetsItsLoweredCore() {
        var tower = shower(439209428, 0, 0, .2, 1);
        var shaft = RainShaft.of(tower.volume(), 63, 0);
        int[] span = tower.compute(shaft.centreX, shaft.centreZ);
        assertEquals(2, span.length);
        double bottom = tower.originY() + span[0] * tower.layerSize();
        assertTrue(bottom >= 63 && bottom <= shaft.baseCoreY);
        assertTrue(tower.originY() + span[1] * tower.layerSize() > shaft.baseCoreY);
    }
}
