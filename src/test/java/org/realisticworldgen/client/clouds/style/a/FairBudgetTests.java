package org.realisticworldgen.client.clouds.style.a;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CumulusInstance;
import org.realisticworldgen.client.clouds.map.CumulusShapes;

import java.util.ArrayList;
import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.*;

class FairBudgetTests {
    @Test void directTargetMatchesTheCompleteEnvelopeAcrossLevels() {
        var random = new SplittableRandom(2784);
        for (int lod = 0; lod <= StyleAEnvelope.MAX_LOD; lod++) {
            for (int i = 0; i < 48; i++) {
                double r = random.nextDouble(24, 140);
                var c = new CumulusInstance(random.nextLong(), -768.25 + i, 768.25 - i, r,
                        Math.min(1.42 * r, 74), 311, i / 47., .5);
                var full = StyleAEnvelope.cumulus(c, lod);
                var target = CumulusShapeEnvelope.targetOf(c, lod);
                if (full == null) {
                    assertNull(target);
                    continue;
                }
                int[] units = new int[full.gridNi() * full.gridNk()];
                boolean any = false;
                for (int a = 0; a < full.gridNi(); a++) {
                    for (int b = 0; b < full.gridNk(); b++) {
                        int[] span = full.spans(full.gridI0() + a, full.gridK0() + b);
                        if (span.length == 0) continue;
                        any = true;
                        units[a * full.gridNk() + b] = (span[1] - span[0]) * (int) (full.layer / CumulusShapes.UNIT);
                    }
                }
                if (!any) {
                    assertNull(target);
                    continue;
                }
                assertNotNull(target);
                assertEquals(full.gridI0(), target.i0());
                assertEquals(full.gridK0(), target.k0());
                assertEquals(full.gridNi(), target.ni());
                assertEquals(full.gridNk(), target.nk());
                assertEquals(lod, target.level());
                assertEquals(full.y0, target.baseY());
                assertArrayEquals(units, target.units());
            }
        }
    }

    @Test void noThermalExtendsPastTheCompactGrid() {
        for (int id = 0; id < 32; id++) {
            var c = new CumulusInstance(id, -763.5, 764.75, 140, 96, 305, 1, .6);
            var p = StyleAEnvelope.cumulusProfile(c, 0);
            assertTrue(p.sizeGrid());
            for (int x = -21; x <= 21; x++) {
                for (int z = -21; z <= 21; z++) {
                    double px = c.x() + x * p.cell, pz = c.z() + z * p.cell;
                    if (px < p.minX || px > p.maxX || pz < p.minZ || pz > p.maxZ) {
                        assertEquals(0, p.thickness(px, pz));
                    }
                }
            }
        }
    }

    @Test void threeGroundViewsFitTheCombinedR51FaceBudget() {
        double[][][] groups = {
                {{-55,12,65,54,.10}, {33,-14,84,46,.15}, {74,54,42,45,.08}},
                {{-47,-10,78,78,.82}, {51,21,63,62,.70}, {104,8,30,42,.49}},
                {{-76,8,74,81,.9}, {23,-26,61,83,.94}, {74,7,63,87,.83}}
        };
        int total = 0;
        for (int i = 0; i < groups.length; i++) {
            int id = 42 + i * 11;
            var clouds = new ArrayList<StyleAEnvelope>();
            for (var p : groups[i]) {
                var c = new CumulusInstance(++id, p[0], (i == 2 ? -445 : -260) + p[1], p[2], p[3], 320, p[4], .55);
                clouds.add(StyleAEnvelope.cumulus(c, 0));
            }
            var scene = new StyleAMesher.Scene(clouds, StyleAMesher.Frame.at(7800, 0, 0, 65, 0));
            var packed = StyleAPacker.pack(scene.mesh(-480, -960, 480, 120), 0, -480, 0, -960, 0, 1000);
            assertEquals(0, packed.outOfRange() + packed.foreignLevel() + packed.misaligned());
            assertTrue(packed.faces() > 0);
            total += packed.faces();
        }
        assertTrue(total <= 604 + 1243 + 2099, "Packed fair faces " + total);
    }
}
