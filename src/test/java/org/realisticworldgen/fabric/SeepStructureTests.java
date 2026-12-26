package org.realisticworldgen.fabric;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SeepStructureTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static SeepStart.Plan pool(int side) {
        return new SeepStart.Builder(1, "B", 14, 5, side)
                .water(14, 69, 5).water(14, 70, 5)
                .put(15, 69, 5, Blocks.MUD.defaultBlockState()).water(15, 70, 5).cut(15, 71, 5)
                .put(16, 70, 5, Blocks.MUD.defaultBlockState()).build(flat()).plan();
    }

    private static SeepStart.ModelView flat() {
        return new SeepStart.ModelView() {
            public SeepStart.Col column(int x, int z) {return new SeepStart.Col(70, SeepStart.Col.NO_WATER, Double.NaN, 0);}
            public double soilDepth(int x, int z) {return 3;}
            public double surfaceSlope(int x, int z) {return .1;}
            public int sea() {return 63;}
        };
    }

    private static final class Bank implements RiverHeadDecoration.Canvas {
        final Map<BlockPos, BlockState> cells = new HashMap<>();
        int owner = Integer.MIN_VALUE;
        public BlockState get(int x, int y, int z) {
            assertTrue(owner == Integer.MIN_VALUE || (x >= owner && x < owner + 16 && z >= 0 && z < 16));
            return cells.getOrDefault(new BlockPos(x, y, z), (y <= 70 ? Blocks.ANDESITE : Blocks.AIR).defaultBlockState());
        }
        public void set(int x, int y, int z, BlockState b) {
            assertTrue(x >= owner && x < owner + 16 && z >= 0 && z < 16);
            cells.put(new BlockPos(x, y, z), b);
        }
        void apply(SeepStart.Plan p, int min, BoundingBox box) {
            owner = min;
            SeepStart.apply(this, p, min, 0, List.of(box));
            owner = Integer.MIN_VALUE;
        }
    }

    @Test void protectedOpeningAtChunkEdgeRemainsDryInBothOrders() {
        var p = pool(0);
        var box = new BoundingBox(16, 67, 5, 19, 74, 8);
        for (int first : List.of(0, 16)) {
            var bank = new Bank();
            bank.cells.put(new BlockPos(16, 70, 5), Blocks.AIR.defaultBlockState());
            bank.cells.put(new BlockPos(16, 69, 5), Blocks.CHEST.defaultBlockState());
            bank.cells.put(new BlockPos(15, 69, 5), Blocks.CAVE_AIR.defaultBlockState());
            bank.apply(p, first, box);
            bank.apply(p, 16 - first, box);
            assertTrue(bank.get(16, 70, 5).isAir());
            assertTrue(bank.get(16, 69, 5).is(Blocks.CHEST));
            assertTrue(bank.get(14, 70, 5).is(Blocks.WATER));
            assertEquals(List.of(), SeepStart.violations(bank, p));
            assertTrue(bank.get(15, 69, 5).is(Blocks.ANDESITE));
            assertFalse(bank.cells.containsKey(new BlockPos(15, 70, 5)));
            assertFalse(bank.cells.containsKey(new BlockPos(15, 71, 5)));
        }
    }

    @Test void checkActualBoxAtWrappedPosition() {
        var bank = new Bank();
        bank.apply(pool(64), 64, new BoundingBox(80, 70, 5, 80, 70, 5));
        assertTrue(bank.get(79, 70, 5).is(Blocks.ANDESITE));
        assertTrue(bank.get(78, 70, 5).is(Blocks.WATER));
    }

    @Test void diagonalBuriedAndOverheadBoxesDoNotShrinkPool() {
        for (var box : List.of(new BoundingBox(16, 70, 6, 16, 70, 6),
                new BoundingBox(16, 10, 5, 16, 69, 5), new BoundingBox(16, 71, 5, 16, 90, 5))) {
            var bank = new Bank();
            bank.apply(pool(0), 0, box);
            assertTrue(bank.get(15, 70, 5).is(Blocks.WATER));
            assertTrue(bank.get(15, 69, 5).is(Blocks.MUD));
        }
    }

    @Test void protectedNotchOmitsOnlyItsFlowAcrossTheChunkEdge() {
        var lip = Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 1);
        for (int lift : List.of(1, 2)) {
            int w = 70 - lift;
            var b = new SeepStart.Builder(2, "C", 15, 5, 64)
                    .water(16, 70, 5).put(15, 70, 5, lip)
                    .put(15, w, 5, Blocks.BUBBLE_COLUMN.defaultBlockState())
                    .put(15, w - 1, 5, Blocks.BUBBLE_COLUMN.defaultBlockState())
                    .put(15, w - 2, 5, Blocks.SOUL_SAND.defaultBlockState());
            if (lift == 2) b.fall(15, 69, 5);
            var plan = b.build(flat()).plan();
            for (int offset : List.of(0, -64)) for (int first : List.of(0, 16)) {
                int x = 15 + offset;
                // A box beneath the source vetoes its column. A box behind it triggers the bank
                // setback. A buried box behind it does neither and must preserve the whole fall.
                var control = new BoundingBox(x + 2, 10, 5, x + 4, 15, 7);
                for (var box : List.of(new BoundingBox(x + 1, 10, 5, x + 4, 15, 7),
                        new BoundingBox(x + 2, 68, 5, x + 4, 73, 7), control)) {
                    var bank = new Bank();
                    bank.apply(plan, offset + first, box);
                    bank.apply(plan, offset + 16 - first, box);
                    boolean fed = box == control;
                    assertEquals(fed, bank.get(x + 1, 70, 5).is(Blocks.WATER));
                    assertEquals(fed ? lip : Blocks.AIR.defaultBlockState(), bank.get(x, 70, 5));
                    if (lift == 2) assertEquals(fed ? SeepStart.falling() : Blocks.AIR.defaultBlockState(), bank.get(x, 69, 5));
                    assertTrue(bank.get(x, w, 5).is(Blocks.BUBBLE_COLUMN));
                    assertTrue(bank.get(x, w - 1, 5).is(Blocks.BUBBLE_COLUMN));
                    assertTrue(bank.get(x, w - 2, 5).is(Blocks.SOUL_SAND));
                }
            }
        }
    }
}
