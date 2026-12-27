package org.realisticworldgen.fabric.bird;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.fabric.bird.BirdEggs.Species.*;
import static org.realisticworldgen.fabric.bird.BirdNestBlock.*;

class BirdNestBlockTests {
    private static BlockState nest;

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // A private state definition keeps this test independent of mod registry initialization.
        nest=new StateDefinition.Builder<Block,BlockState>(Blocks.STONE).add(KIND,EGGS,BUILT,HATCH,SPECIES)
                .create(Block::defaultBlockState,BlockState::new).any()
                .setValue(KIND,Kind.CUP).setValue(EGGS,0).setValue(BUILT,STAGES).setValue(HATCH,0).setValue(SPECIES,DUCK);
    }

    @Test void cavityBirdsAdoptingCupsCannotLayOnUnrelatedGroundNests() {
        for(var species:java.util.List.of(ROBIN,HUMMINGBIRD)) {
            assertTrue(species.inHollow());
            for(var kind:KIND.getPossibleValues()) {
                var site=nest.setValue(KIND,kind);
                assertEquals(kind==Kind.CUP,laid(site,species)!=null,species+" on "+kind);
            }
            assertEquals(species,laid(nest,species).getValue(SPECIES));
            assertNull(laid(laid(nest,species),DUCK));
        }
        assertNotNull(laid(nest.setValue(KIND,Kind.SCRAPE),DUCK));
        assertNull(laid(nest,WOODPECKER));
    }

    @Test void twoPlayersCannotBothTakeTheLastEgg() {
        var seen=laid(nest,DUCK).setValue(HATCH,2);
        var live=new java.util.concurrent.atomic.AtomicReference<>(seen);
        var next=withEggs(seen,0);
        assertTrue(commit(live.get(),seen,next,s->{live.set(s);return true;}));
        assertSame(nest,live.get());
        assertFalse(commit(live.get(),seen,next,s->fail("duplicate withdrawal")));
    }

    @Test void competingFirstDepositCannotReplaceAnotherSpecies() {
        var live=new java.util.concurrent.atomic.AtomicReference<>(nest);
        assertTrue(commit(live.get(),nest,laid(nest,HERON),s->{live.set(s);return true;}));
        assertFalse(commit(live.get(),nest,laid(nest,DUCK),s->fail("stale first egg")));
        assertEquals(HERON,live.get().getValue(SPECIES));
        assertEquals(1,live.get().getValue(EGGS));
    }

    @Test void deniedWritesAuthorizeNeitherAnItemCostNorAPayout() {
        var one=laid(nest,DUCK);
        assertFalse(commit(nest,nest,one,s->false));
        assertFalse(commit(one,one,nest,s->false));
        assertFalse(commit(one,one,one,s->fail("no change")));
        assertFalse(commit(Blocks.AIR.defaultBlockState(),one,nest,s->fail("replaced nest")));
        assertFalse(commit(one.setValue(HATCH,1),one,nest,s->fail("incubation advanced")));
    }

    @Test void rejectedClutchesNeverReachTheWriter() {
        var one=laid(nest,DUCK);
        for(var seen:java.util.List.of(one.setValue(EGGS,CLUTCH),one.setValue(HATCH,EggClock.NESTLINGS),
                one.setValue(SPECIES,HERON))) {
            assertFalse(commit(seen,seen,laid(seen,DUCK),s->fail("incompatible clutch")));
        }
        assertFalse(commit(nest,nest,laid(nest,MALEO),s->fail("buried species")));
    }

    @Test void partialWithdrawalPreservesIncubationAndFreshCallbacksCanProceed() {
        var clutch=withEggs(nest,CLUTCH).setValue(HATCH,2);
        var partial=withEggs(clutch,CLUTCH-1);
        assertEquals(2,partial.getValue(HATCH));
        assertTrue(commit(clutch,clutch,partial,s->s==partial));
        assertTrue(commit(partial,partial,laid(partial,DUCK),s->s==clutch));
        assertTrue(commit(partial,partial,withEggs(partial,0),s->s==nest));
    }
}
