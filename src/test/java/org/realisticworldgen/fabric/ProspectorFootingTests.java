package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposits.Ore;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.MineralSurvey.District.WORKINGS;

class ProspectorFootingTests {
    @BeforeAll static void setup() {ProspectorTests.setup();}

    // The loaded W7 survey uses WORLD_SURFACE, which sees a layer above the safe footing.
    // Reuse the single extended-radius coal seam and merchant listing path.
    static final class Patch extends MasterSurveyTests.Field {
        BlockState layer = Blocks.AIR.defaultBlockState();
        BlockState footing = Blocks.GRASS_BLOCK.defaultBlockState();
        int floorY = 112;
        boolean obstructed, placed;
        @Override public int height(int x, int z) {
            return Heightmap.Types.WORLD_SURFACE.isOpaque().test(layer) ? floorY + 1 : floorY;
        }
        @Override public BlockState state(int x, int y, int z) {
            if (y == floorY) {reads++; return footing;}
            if (y == floorY + 1) {reads++; return layer;}
            if (obstructed && y == floorY + 2) {reads++; return Blocks.STONE.defaultBlockState();}
            if (y > 112 && y < floorY) {reads++; return Blocks.STONE.defaultBlockState();}
            return super.state(x, y, z);
        }
        @Override public boolean placed(int x, int y, int z) {return placed;}
        MerchantOffers renew(int roll) {
            var rack = new MerchantOffers();
            ProspectorRestock.renew(rack, 5, this, n -> roll, this::listing);
            return rack;
        }
    }

    @Test void thinCoverDoesNotHideTheOnlyReachableMapFromAMasterOrCheckX() {
        var b = new Patch();
        var bare = b.find(WORKINGS);
        assertNotNull(bare);
        var pos = bare.surface();
        var lead = new SurveyTable.Lead(Ore.COAL, pos.getX(), pos.getZ());
        for (var state : List.of(Blocks.SNOW.defaultBlockState(),
                Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 7),
                Blocks.SHORT_GRASS.defaultBlockState())) {
            b.layer = state;
            assertEquals(113, b.height(pos.getX(), pos.getZ()));
            for (int roll = 0; roll < 4; roll++) {
                var offers = b.renew(roll);
                assertEquals(1, offers.size(), state.toString());
                var sale = offers.getFirst();
                assertEquals(10, sale.getCostA().getCount());
                assertEquals(lead, SurveyTable.lead(sale.assemble()));
                int before = b.ids;
                ProspectorRestock.renew(offers, 5, b, n -> 0, b::listing);
                assertEquals(before, b.ids);
                assertEquals(1, offers.size());
            }
            b.reads = 0;
            var hit = SurveyTable.sample(lead, b, () -> List.of(b.coal));
            assertNotNull(hit);
            assertEquals(113, hit.top());
            assertEquals(bare.depth() + 1, hit.depth());
            assertEquals(hit.depth() + 3, b.reads);
        }
    }

    @Test void capStillCountsTheLayerAndDoesNotExtendTheCheck() {
        var b = new Patch();
        var bare = b.find(WORKINGS);
        var pos = bare.surface();
        var lead = new SurveyTable.Lead(Ore.COAL, pos.getX(), pos.getZ());
        b.layer = Blocks.SNOW.defaultBlockState();
        b.floorY = pos.getY() - bare.depth() + MineralSurvey.DEPTH - 1;
        b.reads = 0;
        var limit = SurveyTable.sample(lead, b, () -> List.of(b.coal));
        assertNotNull(limit);
        assertEquals(64, limit.depth());
        assertEquals(67, b.reads);
        b.floorY++;
        b.reads = 0;
        assertNull(SurveyTable.sample(lead, b, () -> fail("out of range")));
        assertEquals(67, b.reads);
    }

    @Test void layerMustNotHideUnsafeGroundOrBypassPlacementExclusion() {
        var b = new Patch();
        var pos = b.find(WORKINGS).surface();
        var lead = new SurveyTable.Lead(Ore.COAL, pos.getX(), pos.getZ());
        b.layer = Blocks.SNOW.defaultBlockState();
        for (var hazard : List.of(Blocks.WATER, Blocks.MAGMA_BLOCK, Blocks.LAVA, Blocks.BEDROCK,
                Blocks.AIR, Blocks.POWDER_SNOW, Blocks.SHORT_GRASS)) {
            b.footing = hazard.defaultBlockState();
            assertTrue(b.renew(3).isEmpty(), hazard.toString());
            assertNull(SurveyTable.sample(lead, b, () -> List.of(b.coal)));
        }
        b.footing = Blocks.GRASS_BLOCK.defaultBlockState();
        b.obstructed = true;
        assertTrue(b.renew(1).isEmpty());
        b.obstructed = false;
        b.placed = true;
        assertTrue(b.renew(0).isEmpty());
        assertNull(SurveyTable.sample(lead, b, () -> List.of(b.coal)));
        b.placed = false;
        b.unloaded = true;
        assertTrue(b.renew(2).isEmpty());
        assertEquals(0, b.ids);
    }
}
