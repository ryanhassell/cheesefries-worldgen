package org.realisticworldgen.fabric;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SeepRimTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static SeepStart.Plan pool(int side, int bottom) {
        var flat = new SeepStart.ModelView() {
            public SeepStart.Col column(int x, int z) {return new SeepStart.Col(70, SeepStart.Col.NO_WATER, Double.NaN, 0);}
            public double soilDepth(int x, int z) {return 3;}
            public double surfaceSlope(int x, int z) {return .1;}
            public int sea() {return 63;}
        };
        var b = new SeepStart.Builder(1, "B", 15, 8, side);
        for (int y = bottom; y <= 70; y++) b.put(16, y, 6, Blocks.BUBBLE_COLUMN.defaultBlockState());
        return b.build(flat).plan();
    }

    private static final class Grid implements RiverHeadDecoration.Canvas {
        final Map<BlockPos, BlockState> writes = new HashMap<>();
        int owner;
        public BlockState get(int x, int y, int z) {
            assertTrue(owner < 0 || (x >= owner && x < owner + 16 && z >= 0 && z < 16));
            var stored = writes.get(new BlockPos(x, y, z));
            if (stored != null) return stored;
            if ((x & 63) == 15 && z == 6 && y >= 67 && y <= 69) return Blocks.CAVE_AIR.defaultBlockState();
            return (y > 70 ? Blocks.AIR : Blocks.ANDESITE).defaultBlockState();
        }
        public void set(int x, int y, int z, BlockState state) {
            assertTrue(x >= owner && x < owner + 16 && z >= 0 && z < 16);
            writes.put(new BlockPos(x, y, z), state);
        }
        void apply(SeepStart.Plan plan, int minX, List<BoundingBox> boxes) {
            owner = minX;
            SeepStart.apply(this, plan, minX, 0, boxes);
            owner = -1;
        }
    }

    @Test void solidCapDoesNotHideOpenSidesOfDeepWaterAcrossChunkEdge() {
        var plan = pool(0, 68);
        var left = new Grid();
        var right = new Grid();
        for (int x : List.of(0, 16)) {
            left.apply(plan, x, List.of());
            right.apply(plan, 16 - x, List.of());
        }
        assertEquals(left.writes, right.writes);
        assertEquals(List.of(), SeepStart.violations(left, plan));
        assertTrue(left.get(15, 68, 6).is(Blocks.ANDESITE));
        assertTrue(left.get(15, 69, 6).is(Blocks.ANDESITE));
        assertTrue(left.get(15, 67, 6).is(Blocks.CAVE_AIR));
        assertFalse(left.writes.containsKey(new BlockPos(15, 70, 6)));
    }

    @Test void wrapUsesPlanCoordinatesAndLeavesExistingBlocksAlone() {
        for (var block : List.of(Blocks.WATER, Blocks.BARREL, Blocks.BEDROCK)) {
            var g = new Grid();
            g.writes.put(new BlockPos(79, 69, 6), block.defaultBlockState());
            g.apply(pool(64, 68), 64, List.of());
            assertTrue(g.get(79, 69, 6).is(block));
            assertTrue(g.get(79, 68, 6).is(Blocks.ANDESITE));
        }
    }

    @Test void noBackfillBelowShallowsOrInsideStructureBoxes() {
        var g = new Grid();
        g.apply(pool(0, 70), 0, List.of());
        g.apply(pool(0, 68), 0, List.of(new BoundingBox(15, 67, 6, 15, 69, 6)));
        assertTrue(g.writes.isEmpty());
    }
}
