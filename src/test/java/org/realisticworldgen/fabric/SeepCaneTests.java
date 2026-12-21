package org.realisticworldgen.fabric;

import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SeepCaneTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static SeepStart.Put water(int x, int y, int z) {
        return new SeepStart.Put(x, y, z, Blocks.WATER.defaultBlockState(), false);
    }

    private static boolean wet(int worldX, List<BoundingBox> boxes, SeepStart.Put... pool) {
        var root = new SeepStart.Put(16, 71, 5, Blocks.SUGAR_CANE.defaultBlockState(), false);
        var plan = new SeepStart.Plan(1, "B", 14, 8, 64, List.of(pool), Map.of(), List.of());
        return SeepStart.byPoolWater(plan, root, worldX, 5, boxes);
    }

    @Test void waterMustTouchTheBaseAtItsOwnLevel() {
        assertFalse(wet(16, List.of(), water(15, 70, 6), water(16, 69, 4), water(16, 71, 4)));
        assertTrue(wet(16, List.of(), water(15, 70, 5)));
    }

    @Test void protectedOrRetreatedWaterCannotSupportAStalk() {
        var box = List.of(new BoundingBox(18, 67, 5, 21, 74, 8));
        assertFalse(wet(16, box, water(17, 70, 5)));
        assertTrue(wet(16, box, water(17, 70, 5), water(16, 70, 4)));
        var wrapped = List.of(new BoundingBox(81, 68, 5, 81, 72, 5));
        assertFalse(wet(80, wrapped, water(17, 70, 5)));
        assertTrue(wet(16, wrapped, water(17, 70, 5)));
    }

    @Test void adjacentChunkMayHaveBlindProtectionForTheRootChunk() {
        var box = List.of(new BoundingBox(16, 67, 7, 19, 74, 10));
        assertFalse(wet(16, box, water(15, 70, 5)));
        assertTrue(wet(16, box, water(15, 70, 5), water(16, 70, 4)));
    }
}
