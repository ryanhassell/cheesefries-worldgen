package org.realisticworldgen.client.clouds.style.c;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.client.clouds.CloudCell;
import org.realisticworldgen.client.clouds.gpu.CloudMarchFieldUniform;

import java.nio.ByteBuffer;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class StyleCStormRowsTests {
    private static final int SLOTS = SoftFieldPack.BUBBLE_SLOTS;
    private static final int TIERS_W = CloudMarchFieldUniform.OFFSET_TIERS + 3 * Float.BYTES;

    @Test void packedPrefixTracksFilteredOverflowAndClearingFrames() {
        float[] bubbles = SoftFieldPack.newBubbleTexture();
        float[] storms = SoftStormPack.newStormTexture();
        var field = new CloudMarchFieldUniform.Values();
        for (int count : new int[]{0, 1, SLOTS + 1, 1, 0}) {
            var cells = new ArrayList<CloudCell>();
            cells.add(cell(100_000)); // Always outside the storm range.
            for (int i = 0; i < count; i++) {
                cells.add(cell(i));
            }
            var packed = StyleCScene.packStorms(cells, 0, 0, 0, 0, 0, 0, 63, null, bubbles, storms);
            assertEquals(1, packed.beyondRange());
            assertEquals(Math.max(0, count - SLOTS), packed.overSlots());
            assertEquals(Math.min(count, SLOTS), packed.written());
            for (int row = 0; row < SLOTS; row++) {
                assertEquals(row < packed.written(), storms[SoftStormPack.channel(row, 0, 3)] >= 1);
                assertEquals(row < packed.written(), bubbles[row * SoftFieldPack.BUBBLE_ROW_TEXELS * 4 + 3] >= 1);
            }
            CloudMarchFieldUniform.setStormRows(field, packed.written());
            assertEquals(packed.written() + 1f, encodedRows(field));
        }
    }

    private static CloudCell cell(int x) {
        return new CloudCell(x, CloudCell.KIND_THUNDER, 1, x, 0, 1, 0, 1200, .5, 20, .01, 1,
                100, 800, 790, 650, 790, 1800, 1, 0);
    }

    @Test void referenceRefillRestoresAllSlotsAfterAnEmptyGameFrame() {
        var field = new CloudMarchFieldUniform.Values();
        assertEquals(0f, encodedRows(field));
        CloudMarchFieldUniform.setStormRows(field, Integer.MAX_VALUE);
        assertEquals(SLOTS + 1f, encodedRows(field));
        CloudMarchFieldUniform.setStormRows(field, -1);
        assertEquals(1f, encodedRows(field));
        CloudMarchFieldUniform.setStormRows(field, 0);
        assertEquals(1f, encodedRows(field));
        var frame = new SoftMarchReference.Frame();
        frame.cumulusTierMap = 123;
        CloudMarchFieldUniform.fill(field, frame, SoftCloudRecords.newGrid(0, 0, 1, 1),
                new SoftMarchReference.Camera(), 0, 0);
        assertEquals(0f, encodedRows(field));
        CloudMarchFieldUniform.setStormRows(field, 1);
        assertEquals(123f, field.v[CloudMarchFieldUniform.OFFSET_TIERS / Float.BYTES]);
    }

    private static float encodedRows(CloudMarchFieldUniform.Values field) {
        var bytes = ByteBuffer.allocate(CloudMarchFieldUniform.SIZE);
        CloudMarchFieldUniform.write(bytes, field);
        return bytes.getFloat(TIERS_W);
    }

    @Test void lastSlotAcceptsExactSizeAndRejectsOneFloatShortWithoutPartialWrites() {
        int slot = SLOTS - 1;
        var storm = SoftStormPack.build(42, 12, 24, 1200, 100, 800, 650, 790, 10, 1.5, 1, 0, 1, 0, 0, 1);
        float[] bubbles = SoftFieldPack.newBubbleTexture();
        float[] exact = SoftStormPack.newStormTexture();
        assertEquals(SLOTS * SoftStormPack.ROW_TEXELS * 4, exact.length);
        float[] shortRow = new float[exact.length - 1];
        assertEquals(1, SoftStormPack.pack(storm, slot, bubbles, shortRow));
        assertEquals(1, SoftStormPack.packShaft(shortRow, slot, 12, 24, 60, .5, 63, 100, 0, 42));
        SoftStormPack.packTiers(shortRow, slot, 1, 2);
        assertArrayEquals(new float[shortRow.length], shortRow);
        assertArrayEquals(new float[bubbles.length], bubbles);

        assertEquals(0, SoftStormPack.pack(storm, slot, bubbles, exact));
        assertEquals(0, SoftStormPack.packShaft(exact, slot, 12, 24, 60, .5, 63, 100, 0, 42));
        SoftStormPack.packTiers(exact, slot, 1, 2);
        assertEquals(12f, exact[SoftStormPack.channel(slot, 0, 0)]);
        assertEquals(60f, exact[SoftStormPack.channel(slot, SoftStormPack.T_SHAFT, 2)]);
        assertEquals(2f, exact[SoftStormPack.channel(slot, SoftStormPack.T_TIER, 1)]);
    }
}
