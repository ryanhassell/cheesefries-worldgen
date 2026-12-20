package org.realisticworldgen.fabric;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class SalmonBankTests {
    private static final BlockPos FISH=new BlockPos(31,65,11);

    @Test void prefersTheNearestBankAcrossOpenWater() {
        var dirt=Set.of(FISH.north(3),FISH.south(2));
        assertEquals(FISH.south(2),SalmonRun.bareBank(FISH,p->true,p->!dirt.contains(p),dirt::contains));
        assertEquals(FISH.west(),SalmonRun.bareBank(FISH,p->true,p->!p.equals(FISH.west()),p->true));
    }

    @Test void cannotFeedAcrossStoneOrBeyondThreeBlocks() {
        var dirt=Set.of(FISH.north(2),FISH.south(4));
        assertNull(SalmonRun.bareBank(FISH,p->true,p->!p.equals(FISH.north())&&!dirt.contains(p),dirt::contains));
        assertNull(SalmonRun.bareBank(FISH,p->true,p->false,p->true));
    }

    @Test void neverReadsAnUnloadedNeighbour() {
        var lastLoaded=FISH.getX();
        assertNull(SalmonRun.bareBank(FISH,p->p.getX()<=lastLoaded,p->{
            assertTrue(p.getX()<=lastLoaded);
            return true;
        },p->fail("No loaded bank")));
        assertNull(SalmonRun.bareBank(FISH,p->false,p->fail("Unloaded source"),p->fail("Unloaded bank")));
    }
}
