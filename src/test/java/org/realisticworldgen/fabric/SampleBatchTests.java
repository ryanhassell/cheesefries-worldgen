package org.realisticworldgen.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SampleBatchTests {
    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var holder = Items.IRON_NUGGET.builtInRegistryHolder();
        if (!holder.areComponentsBound()) holder.bindComponents(DataComponents.COMMON_ITEM_COMPONENTS);
    }

    @Test void onlyLiveOutputHasProofEvenWhenAnotherStackIsIdentical() {
        var pile = new ItemStack(Items.IRON_NUGGET, 2);
        var batch = new SampleBatch();
        batch.finished(pile, 0, "raw_chromite", null);
        assertTrue(batch.owns(pile));
        assertFalse(batch.owns(pile.copy()));
        assertFalse(new SampleBatch().owns(pile));
        assertNull(batch.sample(0));
        assertNull(batch.flux(1));
        assertEquals("raw_chromite", batch.sample(1));
        batch.finished(pile, 2, "raw_bauxite", "fluorite");
        assertFalse(batch.owns(pile), "uncommitted cook");
    }

    @Test void aHopperOrMixedPileCannotTurnOneUnknownNuggetIntoProof() {
        var batch = new SampleBatch();
        var pile = new ItemStack(Items.IRON_NUGGET);
        batch.finished(pile, 0, "raw_chromite", "fluorite");
        pile.grow(1);
        batch.finished(pile, 1, "raw_bauxite", null);
        assertNull(batch.sample(1));
        assertNull(batch.flux(1));
        assertEquals("raw_bauxite", batch.sample(2));
        assertEquals("fluorite", batch.flux(2));
        pile.shrink(1);
        pile.grow(1);
        batch.finished(pile, 1, "raw_bauxite", null);
        assertNull(batch.sample(1));
        assertEquals("raw_bauxite", batch.sample(2));
        assertNull(batch.flux(2), "hopper could have taken the only fluxed unit");
    }

    @Test void newBurnCannotBorrowAFluoriteOrSmeltFromAnEmptyPreviousSlot() {
        var batch = new SampleBatch();
        var pile = new ItemStack(Items.IRON_NUGGET);
        batch.finished(pile, 0, "raw_chromite", "fluorite");
        pile.grow(1);
        batch.finished(pile, 1, "raw_chromite", "fluorite");
        assertEquals("raw_chromite", batch.sample(1));
        assertEquals("fluorite", batch.flux(1));
        pile.setCount(1);
        batch.finished(pile, 0, null, null);
        assertFalse(batch.owns(pile));
        assertNull(batch.sample(1));
        assertNull(batch.flux(1));
    }
}
