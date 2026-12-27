package org.realisticworldgen.fabric;

import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.LandBoulders;

import static org.junit.jupiter.api.Assertions.*;

class SurfaceStructureProtectionTests {
    // A rockfall straddles both axes. Only the southeast chunk has a structure reference.
    private static LandBoulders.Body corner() {
        int width = LandBoulders.MAX_WIDTH;
        int half = LandBoulders.half(width);
        return new LandBoulders.Body(0, 0, LandBoulders.Kind.ROCKFALL, 0, 0, width, 847L, .5,
                -half, -half, half - 1, half - 1);
    }

    private static StructureReach.References<String> references(int startX, int startZ) {
        return (x, z) -> {
            assertTrue(x >= -1 && x <= 0 && z >= -1 && z <= 0, "outside the body footprint");
            return x == 0 && z == 0 ? Map.of("ruin", LongSet.of(ChunkPos.pack(startX, startZ))) : Map.of();
        };
    }

    @Test void aReferenceAcrossBothAxesProtectsTheEntireRockfallThroughFourBlocks() {
        var body = corner();
        var refs = references(0, 0);
        for (int gap : new int[]{4, 5}) {
            int edge = body.maxX() + gap;
            var box = new BoundingBox(edge, 60, edge, 15, 76, 15);
            StructureReach.Starts<String, BoundingBox> starts = (key, x, z) -> box;
            for (int z = -1; z <= 0; z++) for (int x = -1; x <= 0; x++) {
                var rule = LandBoulderBlocks.structures(x, z, refs, starts, b -> b);
                assertEquals(gap == 4, rule.drops(body), "decorating " + x + "," + z);
                assertFalse(LandBoulderBlocks.structures(x, z, refs, starts, b -> null).drops(body),
                        "invalid starts have no protected volume");
            }
            if (gap == 4) {
                assertFalse(LandBoulderBlocks.structures(-1, -1, refs, starts, b -> b,
                        LandBoulderBlocks.Knobs.REAL.withOwnRefs()).drops(body),
                        "own-chunk references alone would leave part of this rock");
            }
        }
    }

    @Test void aStartEightChunksFromOneCornerButNineFromAnotherIsNeverFetched() {
        var body = corner();
        var refs = references(8, 8);
        var reads = new AtomicInteger();
        StructureReach.Starts<String, BoundingBox> starts = (key, x, z) -> {
            reads.incrementAndGet();
            return new BoundingBox(15, 60, 15, 130, 76, 130);
        };
        for (int z = -1; z <= 0; z++) for (int x = -1; x <= 0; x++) {
            assertTrue(LandBoulderBlocks.structures(x, z, refs, starts, b -> b).drops(body));
        }
        assertEquals(0, reads.get(), "all four chunks must refuse before fetching the blind start");
        assertFalse(LandBoulderBlocks.structures(0, 0, refs, starts, b -> b,
                LandBoulderBlocks.Knobs.REAL.withReachFromDecorating()).drops(body),
                "centre-only reach would let the southeast corner through");
        assertEquals(1, reads.get());
    }
}
