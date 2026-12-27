package org.realisticworldgen.client.clouds.style.b;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.DeckField;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PuffyDeckColumnTests {
    // Delegate each sample through the generic shape path to retain a voxel-by-voxel reference.
    private static PuffyShapes.Shape scalar(PuffyShapes.Deck d) {
        return new PuffyShapes.Shape() {
            {
                minX = d.minX; maxX = d.maxX;
                minY = d.minY; maxY = d.maxY;
                minZ = d.minZ; maxZ = d.maxZ;
                kind = d.kind; sigma = d.sigma; baseY = d.baseY;
                albedo = d.albedo; fringeChance = d.fringeChance; feature = d.feature;
            }

            @Override public double sdf(double x, double y, double z) {
                return d.sdf(x, y, z);
            }
        };
    }

    @Test void columnSamplingPreservesDistancesOwnersAndRimsAcrossTileEdges() {
        var bank = DeckField.of(254, 350, true, 1);
        var deep = PuffyShapes.deck(bank, -76, 64 - 1e-6, -40, 72);
        var thin = PuffyShapes.deck(DeckField.of(246, 274, true, 0), -41, 94, -16, 35);
        var scud = PuffyShapes.scud(bank, 2, -3, -76, 64 - 1e-6, -40, 72);
        assertNotNull(scud);
        for (int size : PuffyVoxeliser.SIZES) {
            var actual = new PuffyVoxeliser(List.of(deep, scud, thin), -40, 190, 0, size);
            var expected = new PuffyVoxeliser(List.of(scalar(deep), scud, scalar(thin)), -40, 190, 0, size);
            actual.voxelise();
            expected.voxelise();
            assertEquals(expected.tiles().size(), actual.tiles().size());
            assertTrue(actual.solidVoxels > 0);
            for (var t : expected.tiles()) {
                var got = actual.tileAt(t.tx, t.tz);
                assertNotNull(got);
                assertEquals(t.firstY, got.firstY);
                assertArrayEquals(t.sdf, got.sdf);
                assertArrayEquals(t.owner, got.owner);
                assertArrayEquals(t.state, got.state);
            }
            assertEquals(expected.countFaces(), actual.countFaces());
        }
    }
}
