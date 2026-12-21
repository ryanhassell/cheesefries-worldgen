package org.realisticworldgen.client.clouds.style.a;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.RainShaft;
import org.realisticworldgen.client.clouds.StormVolume;
import org.realisticworldgen.planet.atmosphere.CloudGeometry;

import static org.junit.jupiter.api.Assertions.*;

class SupercellHeadTests {
    private static StyleAEnvelope.Storm cloud(int kind, double wind, double age, double x, double z, int lod) {
        var h = new CloudGeometry.CellHeights();
        int stage = age > .6 ? CloudGeometry.STAGE_DISSIPATING : CloudGeometry.STAGE_MATURE;
        CloudGeometry.cellColumn(63, 74, 436, stage, age, wind, h);
        var cell = new CloudCell(51, kind, stage, 0, 0, 8 * x, 8 * z, 840, age, wind, .004,
                5, h.baseY, h.topY, h.elY, h.anvilBaseY, h.anvilTopY, h.anvilSpread * 840, x, z);
        var v = StormVolume.of(cell);
        return new StyleAEnvelope.Storm(v, RainShaft.of(v, 63, 0), lod, SupercellProfile.of(cell, v, 63), false);
    }

    private static double top(StyleAEnvelope.Storm cloud, double x, double z) {
        int[] spans = cloud.compute(x, z);
        assertTrue(spans.length > 0);
        return cloud.originY() + spans[spans.length - 1] * cloud.layerSize();
    }

    @Test void raisedCrestExtendsFromTheDomeAndTurnsWithTheShear() {
        for (int lod : new int[]{0, 1, 2}) {
            var east = cloud(CloudCell.KIND_SUPERCELL, 34, .36, 1, 0, lod);
            var south = cloud(CloudCell.KIND_SUPERCELL, 34, .36, 0, 1, lod);
            double flat = east.volume().anvilFlatTopY();
            for (int x = 96; x <= 264; x += 12) {
                double crest = top(east, x, 0);
                assertTrue(crest > flat, "plume interrupted at " + x);
                assertEquals(crest, top(south, 0, x), 1e-6);
                assertTrue(crest <= east.volume().elY() + .5 * east.layerSize());
            }
            assertTrue(top(east, 630, 0) <= flat + .5 * east.layerSize());
        }
    }

    @Test void ordinaryWeakAndSpentStormsKeepTheirAnvils() {
        for (var c : new StyleAEnvelope.Storm[]{
                cloud(CloudCell.KIND_THUNDER, 34, .36, 1, 0, 1),
                cloud(CloudCell.KIND_SUPERCELL, 17, .36, 1, 0, 1),
                cloud(CloudCell.KIND_SUPERCELL, 34, .85, 1, 0, 1)}) {
            double flat = c.volume().anvilFlatTopY();
            for (int x = 216; x <= 504; x += 24) {
                assertTrue(top(c, x, 0) <= flat + .5 * c.layerSize());
            }
        }
    }
}
