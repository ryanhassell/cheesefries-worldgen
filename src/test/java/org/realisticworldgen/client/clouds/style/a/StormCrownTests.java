package org.realisticworldgen.client.clouds.style.a;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.RainShaft;
import org.realisticworldgen.client.clouds.StormVolume;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import static org.junit.jupiter.api.Assertions.*;

class StormCrownTests {
    private static StyleAEnvelope.Storm storm(int stage, double age, double wind) {
        var h = new CloudGeometry.CellHeights();
        CloudGeometry.cellColumn(63, 40, 600, stage, age, wind, h);
        var v = StormVolume.of(new CloudCell(5, CloudCell.KIND_THUNDER, stage, 0, 0, 4, 1, 640, age, wind,
                .0001, 3, h.baseY, h.topY, h.elY, h.anvilBaseY, h.anvilTopY, h.anvilSpread * 640, 1, 0));
        return new StyleAEnvelope.Storm(v, RainShaft.of(v, 63, 0), 1);
    }

    @Test void fullTowerMeetsItsAnvilButTheDownwindShelfStillOverhangs() {
        for (double wind : new double[]{12, 18, 40}) {
            var storm = storm(CloudGeometry.STAGE_MATURE, .56, wind);
            int[] crown = storm.compute(-36, -36);
            int[] tip = storm.compute(1100, 0);
            assertEquals(2, crown.length, "unbroken tower at updraft " + wind);
            assertEquals(2, tip.length);
            assertTrue(tip[0] > crown[0] && tip[1] == crown[1]);
            assertEquals(0, storm.compute(-1100, 0).length);
        }
    }

    @Test void growingTowerHasNoInventedAnvil() {
        assertEquals(0, storm(CloudGeometry.STAGE_TOWERING, .1, 10).compute(1100, 0).length);
    }
}
