package org.realisticworldgen.fabric;

import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.fabric.ageing.AgeingMetals;
import org.realisticworldgen.fabric.ageing.BronzeRule;

import static org.junit.jupiter.api.Assertions.*;

final class SaltPatinaTests {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void everyCopperStateMovesExactlyOnceOrStaysSealed() {
        for (var family : List.of(Blocks.COPPER_BLOCK, Blocks.CUT_COPPER, Blocks.CUT_COPPER_SLAB, Blocks.CUT_COPPER_STAIRS)) {
            var ages = family.weathering();
            verify(ages.unaffected(), ages.exposed());
            verify(ages.exposed(), ages.weathered());
            verify(ages.weathered(), ages.oxidized());
            verify(ages.oxidized(), ages.oxidized());
            family.waxed().forEach(block -> verify(block, block));
        }
    }

    private static void verify(Block from, Block to) {
        for (var before : from.getStateDefinition().getPossibleStates()) {
            var after = SaltItem.result(before);
            assertNotNull(after);
            assertSame(to, after.getBlock());
            if (from == to) assertSame(before, after);
            for (var key : before.getProperties()) assertEquals(before.getValue(key), after.getValue(key));
        }
    }

    @Test void otherCopperShapesAndOrdinarySupportsStillDelegateToPlacement() {
        for (var family : List.of(Blocks.COPPER_CHEST, Blocks.COPPER_DOOR, Blocks.COPPER_TRAPDOOR,
                Blocks.COPPER_GRATE, Blocks.COPPER_BULB, Blocks.COPPER_BARS, Blocks.COPPER_CHAIN,
                Blocks.COPPER_LANTERN, Blocks.COPPER_GOLEM_STATUE, Blocks.CHISELED_COPPER, Blocks.LIGHTNING_ROD)) {
            for (var block : family.asList())
                for (var state : block.getStateDefinition().getPossibleStates())
                    assertNull(SaltItem.result(state), state::toString);
        }
        for (var block : List.of(Blocks.STONE, Blocks.COPPER_ORE, Blocks.RAW_COPPER_BLOCK, Blocks.IRON_BLOCK))
            assertNull(SaltItem.result(block.defaultBlockState()));
    }

    @Test void saltIsTheShelteredBronzeOverrideOnly() {
        assertTrue(AgeingMetals.BRONZE.saltable());
        assertFalse(AgeingMetals.SILVER.saltable());
        assertFalse(AgeingMetals.LATERITE.saltable());
        assertFalse(BronzeRule.mayMoveOn(BronzeRule.BROWN, false, false, false, false));
        assertTrue(BronzeRule.mayMoveOn(BronzeRule.BROWN, false, false, false, true));
        assertFalse(BronzeRule.mayMoveOn(BronzeRule.GREEN, true, true, true, true));
    }
}
