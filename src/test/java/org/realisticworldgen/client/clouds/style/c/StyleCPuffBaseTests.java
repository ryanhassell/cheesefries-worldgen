package org.realisticworldgen.client.clouds.style.c;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StyleCPuffBaseTests {
    @Test void lowerShelfRollsUpAtRimWithNoExtensionBelowBase() {
        var grid = SoftCloudRecords.newGrid(0, 0, 256, 1);
        assertTrue(SoftCloudRecords.write(grid, 0, 0, 0, 0, 96, 72, 200, 272, 17));
        grid.data[7] = 1; // Isolate the main lobe. A wide footprint filters all noise octaves.
        var storms = SoftStormPack.newStormTexture();
        var fields = new SoftMarchReference.Fields(SoftFieldPack.newLayerMap(), grid,
                SoftFieldPack.newBubbleTexture(), storms, null);
        var frame = new SoftMarchReference.Frame();
        frame.game = true;
        var ref = new SoftMarchReference(fields, frame, null, 1, 1);
        assertEquals(0, puff(ref, grid, 0, -0.01));
        assertEquals(0, puff(ref, grid, 0, 0));
        assertTrue(puff(ref, grid, 0, 1) > 0 && puff(ref, grid, 0, 1) < .5);
        assertTrue(puff(ref, grid, 0, 3) > .9);
        assertTrue(puff(ref, grid, 48, 3) < .1);
        assertTrue(puff(ref, grid, 48, 7) > .5);

        double shoulder = puff(ref, grid, 48, 11);
        frame.game = false;
        assertEquals(shoulder, puff(ref, grid, 48, 11));
        assertEquals(1, puff(ref, grid, 0, 0));

        // Storm flanks share the puff routine but use a separate texture and their original profile.
        frame.game = true;
        storms[2] = 200;
        storms[3] = 1;
        storms[4] = 272;
        storms[8] = 128;
        storms[10] = 1;
        storms[11] = 1;
        System.arraycopy(grid.data, 0, storms, 4 * SoftStormPack.T_FLANK, grid.data.length);
        assertEquals(1, ref.stormTower(0, 0, 0, 200, 0, 32));
    }

    private static double puff(SoftMarchReference ref, SoftCloudRecords.Grid g, double x, double h) {
        return ref.puffDensity(g.data, 0, 0, 0, 0, 0, x, 200 + h, 0, 32);
    }
}
