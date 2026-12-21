package org.realisticworldgen.client.clouds.style.a;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CumulusInstance;
import org.realisticworldgen.client.clouds.map.CumulusShapes;

import static org.junit.jupiter.api.Assertions.*;

class FairCrownTests {
    private static CumulusInstance cloud(long id, double growth) {
        return new CumulusInstance(id, 6, 6, 84, 80, 320, growth, .5);
    }

    @Test void aBankHasBothCentralAndLateralCrownsWithinItsPackedBudget() {
        int lateral = 0, central = 0, faces = 0;
        var frame = StyleAMesher.Frame.at(7800, 0, 0, 65, 0);
        for (int i = 0; i < 96; i++) {
            var c = cloud(i, 1);
            var target = CumulusShapeEnvelope.targetOf(c, 0);
            int peak = Arrays.stream(target.units()).max().orElseThrow();
            double nearest = Double.POSITIVE_INFINITY;
            for (int j = 0; j < target.units().length; j++) {
                if (target.units()[j] != peak) continue;
                int x = target.i0() + j / target.nk(), z = target.k0() + j % target.nk();
                nearest = Math.min(nearest, Math.hypot(x, z) * StyleAMesher.cellSize(0));
            }
            if (nearest >= .30 * c.radius()) lateral++;
            if (nearest == 0) central++;
            var scene = new StyleAMesher.Scene(List.of(StyleAEnvelope.cumulus(c, 0)), frame);
            var packed = StyleAPacker.pack(scene.mesh(-384, -384, 384, 384), 0, -384, 0, -384, 0, 1000);
            assertEquals(0, packed.outOfRange() + packed.misaligned() + packed.foreignLevel());
            faces += packed.faces();
        }
        assertTrue(central >= 24 && lateral >= 16, "central " + central + ", lateral " + lateral);
        assertTrue(faces <= 93272, "r53 face budget exceeded: " + faces);
    }

    @Test void flankTravelsWithTheCloudAndCoarseSamplesKeepTheirCore() {
        for (int lod = 0; lod <= 2; lod++) {
            var c = cloud(55, 1);
            var a = CumulusShapeEnvelope.targetOf(c, lod);
            var moved = new CumulusInstance(c.id(), c.x() + 768, c.z() - 768, c.radius(), c.depth(),
                    c.baseY(), c.growth(), c.lifePhase());
            var b = CumulusShapeEnvelope.targetOf(moved, lod);
            assertArrayEquals(a.units(), b.units());
            int central = StyleAEnvelope.cumulusProfile(c, lod).thickness(c.x(), c.z());
            if (lod == 0) assertTrue(central < Arrays.stream(a.units()).max().orElseThrow());
            if (lod == 2) assertEquals(5, central);
        }
    }

    @Test void growthPauseAndDetailChangeRetainTheSameShapeOwner() {
        var shapes = new CumulusShapes();
        int last = 0;
        for (int i = 1; i <= 40; i++) {
            var t = CumulusShapeEnvelope.targetOf(cloud(55, i / 40.), 0);
            int peak = Arrays.stream(t.units()).max().orElseThrow();
            assertTrue(peak >= last && peak <= last + 1 && peak <= 20);
            last = peak;
        }
        int sec = 0;
        for (int lod : new int[]{0, 1, 2, 1, 0}) {
            var targets = Map.of(55L, CumulusShapeEnvelope.targetOf(cloud(55, 1), lod));
            shapes.advance(3, targets, lod, ++sec);
            var shape = shapes.get(55);
            assertTrue(shape.columnsOn() > 0);
            int[] held = shape.unitsCopy();
            assertFalse(shapes.advance(3, targets, lod, sec));
            assertArrayEquals(held, shapes.get(55).unitsCopy());
        }
        assertEquals(1, shapes.firstSights());
    }
}
