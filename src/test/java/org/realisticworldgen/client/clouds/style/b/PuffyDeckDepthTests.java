package org.realisticworldgen.client.clouds.style.b;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.DeckField;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PuffyDeckDepthTests {
    @Test void aFortyBlockBankCoversTheCameraAtEveryVoxelLevel() {
        var deck = PuffyShapes.deck(DeckField.of(188, 228, true, 0), -5376, -5120, 2688, 2944);
        for (int size : new int[]{2, 4, 8, 16}) {
            var voxels = new PuffyVoxeliser(List.of(deck), -5215.5, 118, 2784.5, size);
            voxels.voxelise();
            for (double x = -5376 + size * .5; x < -5120; x += size) {
                for (double z = 2688 + size * .5; z < 2944; z += size) {
                    boolean covered = false;
                    for (double y = 176 + size * .5; y < 240; y += size) {
                        if (voxels.stateAt(x, y, z) != PuffyVoxeliser.EMPTY) {
                            covered = true;
                            break;
                        }
                    }
                    assertTrue(covered, () -> "missing bank at voxel size " + size);
                }
            }
        }
    }

    @Test void thinBanksKeepAnInteriorAndDeepBanksRetainTheirProfile() {
        for (double depth : new double[]{8, 16, 24, 40, 80, 160}) {
            var deck = PuffyShapes.deck(DeckField.of(200, 200 + depth, true, 0), -5000, 5000, -5000, 5000);
            for (int x = -4800; x < 4800; x += 137) for (int z = -4800; z < 4800; z += 179) {
                double base = deck.baseAt(x, z);
                assertTrue(deck.sdf(x, base + Math.min(8, depth * .3), z) > 0);
                assertTrue(deck.sdf(x, 194, z) < 0);
                assertTrue(deck.sdf(x, 202 + depth, z) < 0);
                if (depth == 160) assertTrue(deck.sdf(x, 265, z) > 0);
            }
        }
    }
}
