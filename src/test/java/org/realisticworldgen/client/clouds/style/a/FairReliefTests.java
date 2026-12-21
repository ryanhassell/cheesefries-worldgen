package org.realisticworldgen.client.clouds.style.a;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CumulusInstance;
import org.realisticworldgen.client.clouds.map.CumulusShapes;

import java.util.Map;
import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.*;

class FairReliefTests {
    private static CumulusInstance puff(long seed, double x, double z, double radius, double growth) {
        return new CumulusInstance(seed, x, z, radius, Math.min(54, 1.42 * radius), 320, growth, .45);
    }

    @Test void thinNeighboursTouchAcrossTheRimAndTheRetainedMeshAgrees() {
        var shapes = new CumulusShapes();
        int neighbours = 0;
        for (int lod = 0; lod < 2; lod++) {
            for (int i = 1; i <= 24; i++) {
                var c = puff(i + 100 * lod, 768 + i, -768 - i, 36 + i * 3, .06 + .008 * i);
                var target = StyleAEnvelope.cumulus(c, lod);
                var t = CumulusShapeEnvelope.targetOf(c, lod);
                if (t == null) continue;
                shapes.advance(c.id(), Map.of(c.id(), t), lod, 60);
                var held = CumulusShapeEnvelope.of(shapes.ofTile(c.id()).getFirst());
                for (int x = t.i0(); x < t.i0() + t.ni(); x++) {
                    for (int z = t.k0(); z < t.k0() + t.nk(); z++) {
                        var span = held.spans(x, z);
                        assertArrayEquals(target.spans(x, z), span);
                        if (span.length == 0) continue;
                        assertTrue(span[0] * held.layerSize() >= 0 && span[0] * held.layerSize() <= 8);
                        for (int axis = 0; axis < 2; axis++) {
                            var other = held.spans(x + axis, z + 1 - axis);
                            if (other.length == 0) continue;
                            neighbours++;
                            assertTrue(Math.max(span[0], other[0]) < Math.min(span[1], other[1]));
                        }
                    }
                }
            }
        }
        assertTrue(neighbours > 500);
    }

    @Test void movingOneTileDoesNotReseedTheLobes() {
        var r = new SplittableRandom(42);
        for (int lod = 0; lod < 3; lod++) {
            int shift = (int) (768 / StyleAMesher.cellSize(lod));
            for (int i = 0; i < 10; i++) {
                var c = puff(r.nextLong(), 7, -13, 24 + 10 * i, .67);
                var a = StyleAEnvelope.cumulus(c, lod);
                var b = StyleAEnvelope.cumulus(puff(c.id(), 775, -781, c.radius(), c.growth()), lod);
                for (int x = a.gridI0(); x < a.gridI0() + a.gridNi(); x++) {
                    for (int z = a.gridK0(); z < a.gridK0() + a.gridNk(); z++) {
                        assertArrayEquals(a.spans(x, z), b.spans(x + shift, z - shift));
                    }
                }
            }
        }
    }

    @Test void emergenceRespectsTheMatureDepthAndKeepsTheGrid() {
        assertNull(StyleAEnvelope.cumulus(puff(41, 6, 6, 65, 0), 0));
        int previous = 0;
        for (int step = 1; step <= 54; step++) {
            var c = puff(41, 6, 6, 65, step / 54.);
            var e = StyleAEnvelope.cumulus(c, 0);
            int[] middle = e.spans(0, 0);
            int thickness = middle.length == 0 ? 0 : middle[1] - middle[0];
            assertTrue(thickness >= previous && thickness <= previous + 1);
            assertTrue(thickness * e.layerSize() <= c.depth() + e.layerSize() / 2);
            previous = thickness;
        }
        assertEquals(54, previous * 4, 2);
    }

    @Test void heldCloudKeepsItsFootprintOnPauseAndPacksAtCoarserDetail() {
        var shapes = new CumulusShapes();
        var c = puff(17, 765, -780, 82, .44);
        var first = CumulusShapeEnvelope.targetOf(c, 0);
        assertTrue(shapes.advance(6, Map.of(c.id(), first), 0, 1));
        int[] original = shapes.get(c.id()).unitsCopy();
        var next = puff(17, 765, -780, 82, .91);
        var changed = CumulusShapeEnvelope.targetOf(next, 0);
        assertFalse(shapes.advance(6, Map.of(c.id(), changed), 0, 1));
        assertArrayEquals(original, shapes.get(c.id()).unitsCopy());
        for (int lod : new int[]{1, 2, 1, 0}) {
            var t = CumulusShapeEnvelope.targetOf(next, lod);
            shapes.advance(6, Map.of(c.id(), t), lod, 2);
            var held = CumulusShapeEnvelope.of(shapes.get(c.id()));
            var frame = StyleAMesher.Frame.at(7800, 0, 768, 65, -768);
            var mesh = new StyleAMesher.Scene(java.util.List.of(held), frame).mesh(384, -1152, 1152, -384);
            var packed = StyleAPacker.pack(mesh, lod, 384, 0, -1152, 0, 1000);
            assertTrue(packed.faces() > 0);
            assertEquals(0, packed.outOfRange() + packed.misaligned() + packed.foreignLevel());
        }
    }
}
