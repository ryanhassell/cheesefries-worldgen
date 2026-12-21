package org.realisticworldgen.client.clouds.style.a;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.CloudSource;
import org.realisticworldgen.client.clouds.CumulusField;
import org.realisticworldgen.client.clouds.CumulusInstance;
import org.realisticworldgen.client.clouds.LayerStack;
import org.realisticworldgen.client.clouds.map.CumulusShapes;

import static org.junit.jupiter.api.Assertions.*;

class FairSkyTests {
    private static final class Sky implements CloudSource {
        float cover = .15f;
        public long sourceId() { return 42; }
        public double tick() { return 7800; }
        public boolean ready() { return true; }
        public void layers(double x, double z, double ground, LayerStack out) {
            out.lowType = LayerStack.CUMULUS;
            out.lowBaseY = 260;
            out.lowTopY = 360;
            out.lowCover = cover;
        }
        public void cells(double x, double z, double r, List<CloudCell> out) {}
        public void steeringWind(double x, double z, int group, double[] out) {}
        public float rainIntensity(double x, double z) { return 0; }
    }

    private final Sky sky = new Sky();
    private final CumulusField field = new CumulusField(sky.sourceId());

    private Map<Long, CumulusInstance> collect(int edge, double dx, double dz) {
        var byId = new HashMap<Long, CumulusInstance>();
        var clouds = new ArrayList<CumulusInstance>();
        for (int z = -3072; z < 3072; z += edge) {
            for (int x = -3072; x < 3072; x += edge) {
                clouds.clear();
                field.collect(sky, 63, x, z, x + edge, z + edge, dx, dz, sky.tick(), clouds);
                for (var c : clouds) {
                    assertTrue(c.x() >= x + dx && c.x() < x + edge + dx);
                    assertTrue(c.z() >= z + dz && c.z() < z + edge + dz);
                    assertNull(byId.put(c.id(), c), "duplicate tile owner");
                }
            }
        }
        return byId;
    }

    @Test void banksAndClearGapsPersistAcrossTileSplitsAndDrift() {
        var all = collect(6144, 0, 0);
        // Replace the same cache slots far away, then revisit the original site in tiles.
        field.collect(sky, 63, 8448, 8448, 14592, 14592, 0, 0, sky.tick(), new ArrayList<>());
        assertEquals(all, collect(768, 0, 0));
        var moving = collect(768, -205.5, 299.75);
        assertEquals(all.keySet(), moving.keySet());
        int[] bins = new int[64];
        for (var c : all.values()) {
            var next = moving.get(c.id());
            assertEquals(c.x() - 205.5, next.x());
            assertEquals(c.z() + 299.75, next.z());
            assertEquals(c.growth(), next.growth());
            assertTrue(c.radius() >= CumulusField.RADIUS_MIN && c.radius() <= CumulusField.RADIUS_MAX);
            bins[(int) ((c.x() + 3072) / 768) + 8 * (int) ((c.z() + 3072) / 768)]++;
        }
        double mean = all.size() / 64.0;
        double variance = Arrays.stream(bins).mapToDouble(n -> (n - mean) * (n - mean)).average().orElseThrow();
        assertTrue(mean > 1 && Math.sqrt(variance) > .78 * mean, "even spacing on uniform dry air");
    }

    @Test void emptyAirStaysEmptyAndNormalCoverIsStillCalibrated() {
        sky.cover = 0;
        assertTrue(collect(6144, 0, 0).isEmpty());
        for (double cover : new double[]{.05, .15, .25, .35}) {
            assertEquals(cover, field.expectedCover(field.birthChance(cover)), .002);
        }
    }

    @Test void heldBaseStaysOnThePackingGridWhenDetailFalls() {
        var shapes = new CumulusShapes();
        var fine = new CumulusShapes.Target(0, 0, 0, 2, 2, new int[]{4,4,4,4}, 260, 12, 12, 40);
        var coarse = new CumulusShapes.Target(1, 0, 0, 1, 1, new int[]{4}, 264, 12, 12, 40);
        shapes.advance(1, Map.of(2L, fine), 0, 300);
        shapes.advance(1, Map.of(2L, coarse), 1, 300);
        var mesh = CumulusShapeEnvelope.of(shapes.ofTile(1).getFirst());
        assertNotNull(mesh);
        assertEquals(1, mesh.lod());
        assertEquals(0, mesh.originY() % mesh.layerSize());
    }
}
