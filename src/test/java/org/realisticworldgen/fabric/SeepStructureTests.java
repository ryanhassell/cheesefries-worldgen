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

class SeepStructureTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static SeepStart.Plan pool(int side) {
        var flat = new SeepStart.ModelView() {
            public SeepStart.Col column(int x, int z) {return new SeepStart.Col(70, SeepStart.Col.NO_WATER, Double.NaN, 0);}
            public double soilDepth(int x, int z) {return 3;}
            public double surfaceSlope(int x, int z) {return .1;}
            public int sea() {return 63;}
        };
        return new SeepStart.Builder(1, "B", 14, 5, side)
                .water(14, 69, 5).water(14, 70, 5)
                .put(15, 69, 5, Blocks.MUD.defaultBlockState()).water(15, 70, 5).cut(15, 71, 5)
                .put(16, 70, 5, Blocks.MUD.defaultBlockState()).build(flat).plan();
    }

    private static final class Bank implements RiverHeadDecoration.Canvas {
        final Map<BlockPos, BlockState> cells = new HashMap<>();
        int owner = -1;
        public BlockState get(int x, int y, int z) {
            assertTrue(owner < 0 || (x >= owner && x < owner + 16 && z >= 0 && z < 16));
            return cells.getOrDefault(new BlockPos(x, y, z), (y <= 70 ? Blocks.ANDESITE : Blocks.AIR).defaultBlockState());
        }
        public void set(int x, int y, int z, BlockState b) {
            assertTrue(x >= owner && x < owner + 16 && z >= 0 && z < 16);
            cells.put(new BlockPos(x, y, z), b);
        }
        void apply(SeepStart.Plan p, int min, BoundingBox box) {
            owner = min;
            SeepStart.apply(this, p, min, 0, List.of(box));
            owner = -1;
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
}
